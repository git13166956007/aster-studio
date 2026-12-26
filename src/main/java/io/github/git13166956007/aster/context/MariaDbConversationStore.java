package io.github.git13166956007.aster.context;

import io.github.git13166956007.aster.agent.ChatMessage;
import io.github.git13166956007.aster.security.TenantContext;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import tools.jackson.databind.ObjectMapper;
import io.github.git13166956007.aster.session.event.MariaDbSessionEventLog;
import io.github.git13166956007.aster.session.event.SessionEventCodec;
import io.github.git13166956007.aster.session.event.SessionEventLog;
import io.github.git13166956007.aster.session.event.SessionEventProjection;
import io.github.git13166956007.aster.session.event.SessionEventTypes;

public final class MariaDbConversationStore implements ConversationStore {
    private final String jdbcUrl;
    private final String username;
    private final String password;
    private final ObjectMapper objectMapper;
    private final MariaDbSessionEventLog eventLog;

    public MariaDbConversationStore(String jdbcUrl, String username, String password) {
        this(jdbcUrl, username, password, new ObjectMapper());
    }

    public MariaDbConversationStore(String jdbcUrl, String username, String password, ObjectMapper objectMapper) {
        this.jdbcUrl = jdbcUrl;
        this.username = username;
        this.password = password;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        this.eventLog = new MariaDbSessionEventLog(jdbcUrl, username, password, this.objectMapper);
        ensureSchema();
        io.github.git13166956007.aster.security.MariaDbIdentitySchema.ensure(jdbcUrl, username, password,
                "aster_conversation");
    }

    @Override
    public String open(String conversationId, String title) throws Exception {
        return open(conversationId, title, null);
    }

    @Override
    public String open(String conversationId, String title, String workspaceId) throws Exception {
        return open(conversationId, title, workspaceId, null, ConversationInfo.VISIBILITY_WORKSPACE);
    }

    @Override
    public String open(String conversationId, String title, String workspaceId,
                       String ownerUserId, String visibility) throws Exception {
        String id = conversationId == null || conversationId.trim().isEmpty()
                ? UUID.randomUUID().toString() : conversationId.trim();
        String normalizedVisibility = ConversationInfo.normalizeVisibility(visibility);
        String resolvedOwner = resolveOwner(ownerUserId);
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement(
                    "INSERT IGNORE INTO aster_conversation (id, title, tenant_id, workspace_id, owner_user_id, visibility) VALUES (?, ?, ?, ?, ?, ?)")) {
                statement.setString(1, id);
                statement.setString(2, shorten(title));
                statement.setString(3, TenantContext.get());
                statement.setString(4, workspaceId);
                statement.setString(5, resolvedOwner);
                statement.setString(6, normalizedVisibility);
                int inserted = statement.executeUpdate();
                if (inserted > 0) eventLog.append(connection, id, SessionEventTypes.CREATED,
                        objectMapper.createObjectNode().put("title", shorten(title)));
                else {
                    if (!conversationExists(connection, id) || isRetired(connection, id) || isDeleted(connection, id))
                        throw new IllegalArgumentException("conversation ID is unavailable");
                    String existingWorkspace = workspaceId(connection, id, TenantContext.get());
                    if (workspaceId != null && existingWorkspace != null && !workspaceId.equals(existingWorkspace)) {
                        throw new IllegalArgumentException("conversation belongs to another workspace");
                    }
                }
                connection.commit();
            } catch (Exception exception) {
                connection.rollback();
                throw exception;
            }
        }
        if (isRetiredId(id)) throw new IllegalArgumentException("conversation ID is unavailable");
        return id;
    }

    @Override
    public void updateVisibility(String conversationId, String visibility) throws Exception {
        String normalized = ConversationInfo.normalizeVisibility(visibility);
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                     "UPDATE aster_conversation SET visibility=? WHERE id=? AND tenant_id=? AND retired=0")) {
            statement.setString(1, normalized);
            statement.setString(2, conversationId);
            statement.setString(3, TenantContext.get());
            if (statement.executeUpdate() == 0) {
                throw new IllegalArgumentException("unknown conversation: " + conversationId);
            }
        }
    }

    private static String resolveOwner(String ownerUserId) {
        if (ownerUserId != null && !ownerUserId.isBlank()) return ownerUserId.trim();
        var principal = io.github.git13166956007.aster.security.SecurityContext.get();
        if (principal != null && !"anonymous".equals(principal.userId())) return principal.userId();
        return null;
    }

    private boolean isRetiredId(String conversationId) throws SQLException {
        try (Connection connection = connection()) { return isRetired(connection, conversationId); }
    }

    @Override
    public String workspaceId(String conversationId) throws SQLException {
        try (Connection connection = connection()) {
            return workspaceId(connection, conversationId, TenantContext.get());
        }
    }

    @Override
    public void bindWorkspace(String conversationId, String workspaceId) throws Exception {
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try {
                String current;
                try (PreparedStatement lock = connection.prepareStatement(
                        "SELECT workspace_id FROM aster_conversation WHERE id=? AND tenant_id=? AND retired=0 FOR UPDATE")) {
                    lock.setString(1, conversationId);
                    lock.setString(2, TenantContext.get());
                    try (ResultSet rows = lock.executeQuery()) {
                        if (!rows.next()) throw new IllegalArgumentException("unknown conversation: " + conversationId);
                        current = rows.getString(1);
                    }
                }
                if (current != null && !current.equals(workspaceId))
                    throw new IllegalArgumentException("conversation belongs to another workspace");
                if (current == null) {
                    try (PreparedStatement statement = connection.prepareStatement(
                            "UPDATE aster_conversation SET workspace_id=? WHERE id=? AND tenant_id=?")) {
                        statement.setString(1, workspaceId);
                        statement.setString(2, conversationId);
                        statement.setString(3, TenantContext.get());
                        statement.executeUpdate();
                    }
                }
                connection.commit();
            } catch (Exception exception) {
                connection.rollback();
                throw exception;
            }
        }
    }

    @Override
    public SessionEventLog eventLog() { return eventLog; }

    @Override
    public List<ConversationInfo> list(int limit) throws SQLException {
        if (limit <= 0) return List.of();
        String tenant = TenantContext.get();
        java.util.Map<String, String[]> conversations = new java.util.HashMap<>();
        List<ConversationInfo> result = new ArrayList<>();
        try (Connection connection = connection()) {
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT id, title, workspace_id, owner_user_id, visibility FROM aster_conversation WHERE tenant_id=? AND retired=0")) {
                statement.setString(1, tenant);
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) {
                        conversations.put(rows.getString("id"), new String[] {
                                rows.getString("title"),
                                rows.getString("workspace_id"),
                                rows.getString("owner_user_id"),
                                rows.getString("visibility")
                        });
                    }
                }
            }
            if (conversations.isEmpty()) return List.of();
            String sql = "SELECT e.session_id, "
                    + "MIN(e.occurred_at) AS created_at, "
                    + "MAX(e.occurred_at) AS updated_at, "
                    + "SUM(CASE WHEN e.sequence_no >= COALESCE(lc.seq, 0) "
                    + "AND e.event_type IN (?, ?, ?) THEN 1 ELSE 0 END) AS message_count "
                    + "FROM aster_session_event e "
                    + "LEFT JOIN ("
                    + "SELECT session_id, "
                    + "MAX(CASE WHEN event_type = ? THEN sequence_no END) AS seq, "
                    + "MAX(CASE WHEN event_type = ? THEN sequence_no END) AS del_seq "
                    + "FROM aster_session_event "
                    + "WHERE tenant_id = ? AND event_type IN (?, ?) "
                    + "GROUP BY session_id"
                    + ") lc ON lc.session_id = e.session_id "
                    + "WHERE e.tenant_id = ? "
                    + "AND (lc.del_seq IS NULL OR (lc.seq IS NOT NULL AND lc.seq > lc.del_seq)) "
                    + "GROUP BY e.session_id "
                    + "ORDER BY updated_at DESC, e.session_id ASC";
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, SessionEventTypes.USER_MESSAGE);
                statement.setString(2, SessionEventTypes.ASSISTANT_MESSAGE);
                statement.setString(3, SessionEventTypes.TOOL_MESSAGE);
                statement.setString(4, SessionEventTypes.CREATED);
                statement.setString(5, SessionEventTypes.DELETED);
                statement.setString(6, tenant);
                statement.setString(7, SessionEventTypes.CREATED);
                statement.setString(8, SessionEventTypes.DELETED);
                statement.setString(9, tenant);
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next() && result.size() < limit) {
                        String id = rows.getString("session_id");
                        String[] meta = conversations.get(id);
                        if (meta == null) continue;
                        Timestamp created = rows.getTimestamp("created_at");
                        Timestamp updated = rows.getTimestamp("updated_at");
                        if (updated == null) continue;
                        String title = meta[0];
                        if (title == null || title.isBlank()) title = "New conversation";
                        result.add(new ConversationInfo(
                                id,
                                title,
                                rows.getInt("message_count"),
                                created == null ? updated.toInstant() : created.toInstant(),
                                updated.toInstant(),
                                meta[1],
                                meta[2],
                                meta[3]));
                    }
                }
            }
        }
        return result;
    }

    @Override
    public void rename(String conversationId, String title) throws Exception {
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try (PreparedStatement statement = connection.prepareStatement(
                    "SELECT 1 FROM aster_conversation WHERE id=? AND tenant_id=? AND retired=0 FOR UPDATE")) {
                statement.setString(1, conversationId);
                statement.setString(2, TenantContext.get());
                try (ResultSet rows = statement.executeQuery()) {
                    if (!rows.next()) throw new IllegalArgumentException("unknown conversation: " + conversationId);
                }
                if (isDeleted(connection, conversationId))
                    throw new IllegalStateException("conversation is deleted: " + conversationId);
                try (PreparedStatement update = connection.prepareStatement(
                        "UPDATE aster_conversation SET title=? WHERE id=?")) {
                    update.setString(1, shorten(title));
                    update.setString(2, conversationId);
                    update.executeUpdate();
                }
                eventLog.append(connection, conversationId, SessionEventTypes.RENAMED,
                        objectMapper.createObjectNode().put("title", shorten(title)));
                connection.commit();
            } catch (Exception exception) {
                connection.rollback();
                throw exception;
            }
        }
    }

    @Override
    public boolean delete(String conversationId) throws Exception {
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try (PreparedStatement stmt = connection.prepareStatement(
                    "SELECT 1 FROM aster_conversation WHERE id=? AND tenant_id=? AND retired=0 FOR UPDATE")) {
                stmt.setString(1, conversationId);
                stmt.setString(2, TenantContext.get());
                try (ResultSet rows = stmt.executeQuery()) {
                    if (!rows.next() || isDeleted(connection, conversationId)) {
                        connection.commit();
                        return false;
                    }
                }
                eventLog.append(connection, conversationId, SessionEventTypes.DELETED, objectMapper.createObjectNode());
                try (PreparedStatement versions = connection.prepareStatement(
                        "DELETE FROM aster_retry_version WHERE tenant_id=? AND conversation_id=?")) {
                    versions.setString(1, TenantContext.get());
                    versions.setString(2, conversationId);
                    versions.executeUpdate();
                }
                connection.commit();
                return true;
            } catch (SQLException | RuntimeException exception) {
                connection.rollback();
                throw exception;
            }
        }
    }

    @Override
    public List<ConversationSearchResult> search(String query, int limit) throws SQLException {
        if (limit <= 0) return List.of();
        List<ConversationSearchResult> result = new ArrayList<>();
        String normalized = query.toLowerCase(java.util.Locale.ROOT);
        for (ConversationInfo info : list(Integer.MAX_VALUE)) {
            if (result.size() >= limit) break;
            SessionEventProjection.Snapshot snapshot = projection(info.id());
            for (int index = 0; index < snapshot.messages().size() && result.size() < limit; index++) {
                ChatMessage message = snapshot.messages().get(index);
                if (message.content() != null && message.content().toLowerCase(java.util.Locale.ROOT).contains(normalized)) {
                    result.add(new ConversationSearchResult(info.id(), index, message.role().value(),
                            message.content(), snapshot.title()));
                }
            }
        }
        return result;
    }

    @Override
    public List<ChatMessage> load(String conversationId, int limit) throws SQLException {
        if (limit <= 0) return List.of();
        try {
            List<ChatMessage> projected = SessionEventProjection.messages(eventLog.read(conversationId));
            int from = Math.max(0, projected.size() - limit);
            return List.copyOf(projected.subList(from, projected.size()));
        } catch (Exception exception) {
            throw new SQLException("failed to read session event stream", exception);
        }
    }

    @Override
    public void append(String conversationId, ChatMessage message) throws Exception {
        append(conversationId, UUID.randomUUID().toString(), message);
    }

    @Override
    public void append(String conversationId, String eventId, ChatMessage message) throws Exception {
        if (message.role() == ChatMessage.Role.SYSTEM) return;
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try {
                if (!lockActiveConversation(connection, conversationId))
                    throw new IllegalArgumentException("unknown conversation: " + conversationId);
                if (isDeleted(connection, conversationId))
                    throw new IllegalStateException("conversation is deleted: " + conversationId);
                if (message.role() == ChatMessage.Role.USER && message.content() != null && !message.content().isBlank()) {
                    try (PreparedStatement untitled = connection.prepareStatement(
                            "SELECT 1 FROM aster_conversation c WHERE c.id=? AND c.tenant_id=? AND c.title=? "
                                    + "AND NOT EXISTS (SELECT 1 FROM aster_session_event e WHERE e.session_id=? "
                                    + "AND e.tenant_id=? AND e.event_type IN (?,?,?))")) {
                        untitled.setString(1, conversationId); untitled.setString(2, TenantContext.get());
                        untitled.setString(3, "新会话"); untitled.setString(4, conversationId);
                        untitled.setString(5, TenantContext.get()); untitled.setString(6, SessionEventTypes.USER_MESSAGE);
                        untitled.setString(7, SessionEventTypes.ASSISTANT_MESSAGE); untitled.setString(8, SessionEventTypes.TOOL_MESSAGE);
                        try (ResultSet rows = untitled.executeQuery()) {
                            if (rows.next()) {
                                String title = shorten(message.content());
                                try (PreparedStatement update = connection.prepareStatement(
                                        "UPDATE aster_conversation SET title=? WHERE id=? AND tenant_id=?")) {
                                    update.setString(1, title); update.setString(2, conversationId);
                                    update.setString(3, TenantContext.get()); update.executeUpdate();
                                }
                                eventLog.append(connection, conversationId, SessionEventTypes.RENAMED,
                                        objectMapper.createObjectNode().put("title", title));
                            }
                        }
                    }
                }
                String eventType = switch (message.role()) {
                    case USER -> SessionEventTypes.USER_MESSAGE;
                    case ASSISTANT -> SessionEventTypes.ASSISTANT_MESSAGE;
                    case TOOL -> SessionEventTypes.TOOL_MESSAGE;
                    case SYSTEM -> null;
                };
                if (eventType != null) eventLog.append(connection, conversationId, eventId, eventType,
                        SessionEventCodec.message(objectMapper, message));
                try (PreparedStatement touch = connection.prepareStatement(
                        "UPDATE aster_conversation SET updated_at=CURRENT_TIMESTAMP(3) WHERE id=? AND tenant_id=?")) {
                    touch.setString(1, conversationId);
                    touch.setString(2, TenantContext.get());
                    touch.executeUpdate();
                }
                connection.commit();
            } catch (Exception exception) {
                connection.rollback();
                throw exception;
            }
        }
    }

    @Override
    public String fork(String conversationId, String title) throws Exception {
        return fork(conversationId, title, sourceIdentity(conversationId));
    }

    /** The source lock precedes both event-head locks, matching managed writes and retention. */
    @Override
    public String fork(String conversationId, String title, SourceIdentity expected) throws Exception {
        return forkAt(conversationId, title, null, expected, false, UUID.randomUUID().toString(), null).conversationId();
    }

    @Override
    public ForkedAtMessage forkBeforeUserMessage(String conversationId, String title, String eventId,
                                                 SourceIdentity expected) throws Exception {
        if (eventId == null || eventId.isBlank()) throw new IllegalArgumentException("message event ID is required");
        var result = forkAt(conversationId, title, eventId, expected, false, UUID.randomUUID().toString(), null);
        return new ForkedAtMessage(result.conversationId(), result.question());
    }

    @Override
    public RetryBranch createRetryBranch(String conversationId, String title, String eventId,
                                          SourceIdentity expected, String targetId, String targetQuestionEventId) throws Exception {
        if (eventId == null || eventId.isBlank()) throw new IllegalArgumentException("message event ID is required");
        var result = forkAt(conversationId, title, eventId, expected, true, targetId, targetQuestionEventId);
        return new RetryBranch(result.conversationId(), result.questionEventId(), result.question());
    }

    private record ForkResult(String conversationId, ChatMessage question, String questionEventId) { }

    private ForkResult forkAt(String conversationId, String title, String beforeEventId,
                              SourceIdentity expected, boolean includeQuestion, String target,
                              String targetQuestionEventId) throws Exception {
        if (expected == null) throw new IllegalArgumentException("unknown conversation: " + conversationId);
        String tenant = TenantContext.get();
        String targetTitle = shorten(title);
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try {
                if (!lockActiveConversation(connection, conversationId))
                    throw new IllegalArgumentException("unknown conversation: " + conversationId);
                // A legacy stream may lack a head. Locking it also excludes direct event-log writers.
                try (PreparedStatement createHead = connection.prepareStatement(
                        "INSERT IGNORE INTO aster_session_event_head (session_id,tenant_id,sequence_no) VALUES (?,?,0)")) {
                    createHead.setString(1, conversationId); createHead.setString(2, tenant);
                    createHead.executeUpdate();
                }
                try (PreparedStatement lockHead = connection.prepareStatement(
                        "SELECT sequence_no FROM aster_session_event_head WHERE session_id=? AND tenant_id=? FOR UPDATE")) {
                    lockHead.setString(1, conversationId); lockHead.setString(2, tenant);
                    try (var rows = lockHead.executeQuery()) {
                        if (!rows.next()) throw new SQLException("source event head is unavailable");
                    }
                }
                if (!expected.equals(sourceIdentity(connection, conversationId)))
                    throw new IllegalStateException("conversation changed during fork; retry");
                long start;
                try (PreparedStatement creation = connection.prepareStatement(
                        "SELECT sequence_no,event_type FROM aster_session_event WHERE tenant_id=? AND session_id=? AND id=?")) {
                    creation.setString(1, tenant); creation.setString(2, conversationId);
                    creation.setString(3, expected.generation());
                    try (var rows = creation.executeQuery()) {
                        if (!rows.next() || !SessionEventTypes.CREATED.equals(rows.getString(2)))
                            throw new IllegalStateException("conversation has no creation event: " + conversationId);
                        start = rows.getLong(1);
                    }
                }
                long sourceEnd;
                try (PreparedStatement maximum = connection.prepareStatement(
                        "SELECT COALESCE(MAX(sequence_no),0) FROM aster_session_event WHERE tenant_id=? AND session_id=?")) {
                    maximum.setString(1, tenant); maximum.setString(2, conversationId);
                    try (var rows = maximum.executeQuery()) { rows.next(); sourceEnd = rows.getLong(1); }
                }
                try (PreparedStatement repairHead = connection.prepareStatement(
                        "UPDATE aster_session_event_head SET sequence_no=GREATEST(sequence_no,?) WHERE session_id=? AND tenant_id=?")) {
                    repairHead.setLong(1, sourceEnd); repairHead.setString(2, conversationId); repairHead.setString(3, tenant);
                    repairHead.executeUpdate();
                }
                long end = sourceEnd;
                ChatMessage question = null;
                tools.jackson.databind.JsonNode questionPayload = null;
                SessionEventCodec.MessageOrigin questionOrigin = null;
                if (beforeEventId != null) {
                    try (PreparedStatement anchor = connection.prepareStatement(
                            "SELECT sequence_no,event_type,payload_json FROM aster_session_event "
                                    + "WHERE tenant_id=? AND session_id=? AND id=? AND sequence_no>?")) {
                        anchor.setString(1, tenant); anchor.setString(2, conversationId);
                        anchor.setString(3, beforeEventId); anchor.setLong(4, start);
                        try (var rows = anchor.executeQuery()) {
                            if (!rows.next() || !SessionEventTypes.USER_MESSAGE.equals(rows.getString(2)))
                                throw new IllegalArgumentException("unknown user message");
                            end = rows.getLong(1) - 1;
                            questionPayload = objectMapper.readTree(rows.getString(3));
                            question = SessionEventCodec.readMessage(questionPayload);
                            questionOrigin = SessionEventCodec.messageOrigin(questionPayload, conversationId, beforeEventId);
                        }
                    }
                }
                if (includeQuestion) {
                    String existingEvent = null;
                    try (PreparedStatement prior = connection.prepareStatement(
                            "SELECT question_event_id FROM aster_retry_version WHERE tenant_id=? "
                                    + "AND origin_conversation_id=? AND origin_event_id=? AND conversation_id=? LIMIT 1")) {
                        prior.setString(1, tenant); prior.setString(2, questionOrigin.conversationId());
                        prior.setString(3, questionOrigin.eventId()); prior.setString(4, target);
                        try (var rows = prior.executeQuery()) { if (rows.next()) existingEvent = rows.getString(1); }
                    }
                    if (existingEvent != null) {
                        if (!existingEvent.equals(targetQuestionEventId))
                            throw new IllegalStateException("retry target message is unavailable");
                        var targetIdentity = sourceIdentity(connection, target);
                        if (targetIdentity == null || !java.util.Objects.equals(expected.workspaceId(), targetIdentity.workspaceId()))
                            throw new IllegalStateException("retry target is unavailable");
                        try (PreparedStatement existing = connection.prepareStatement(
                                "SELECT payload_json FROM aster_session_event WHERE tenant_id=? AND session_id=? AND id=? AND event_type=?")) {
                            existing.setString(1, tenant); existing.setString(2, target); existing.setString(3, existingEvent);
                            existing.setString(4, SessionEventTypes.USER_MESSAGE);
                            try (var rows = existing.executeQuery()) {
                                if (!rows.next()) throw new IllegalStateException("retry target message is unavailable");
                                question = SessionEventCodec.readMessage(objectMapper.readTree(rows.getString(1)));
                            }
                        }
                        connection.commit();
                        return new ForkResult(target, question, existingEvent);
                    }
                }
                try (PreparedStatement create = connection.prepareStatement(
                        "INSERT INTO aster_conversation (id,title,tenant_id,workspace_id,owner_user_id,visibility) VALUES (?,?,?,?,?,?)")) {
                    create.setString(1, target); create.setString(2, targetTitle); create.setString(3, tenant);
                    create.setString(4, expected.workspaceId());
                    create.setString(5, expected.ownerUserId());
                    create.setString(6, expected.visibility());
                    create.executeUpdate();
                }
                try (PreparedStatement head = connection.prepareStatement(
                        "INSERT INTO aster_session_event_head (session_id,tenant_id,sequence_no) VALUES (?,?,1)")) {
                    head.setString(1, target); head.setString(2, tenant); head.executeUpdate();
                }
                String insertSql = "INSERT INTO aster_session_event "
                        + "(id,session_id,sequence_no,occurred_at,event_type,payload_json,tenant_id) "
                        + "VALUES (?,?,?,CURRENT_TIMESTAMP(3),?,?,?)";
                long targetSequence = 1;
                int copiedMessages = 0;
                try (PreparedStatement insert = connection.prepareStatement(insertSql)) {
                    addForkEvent(insert, target, tenant, targetSequence, SessionEventTypes.CREATED,
                            objectMapper.writeValueAsString(objectMapper.createObjectNode().put("title", targetTitle)));
                    insert.executeBatch();
                    long cursor = start;
                    while (cursor < end) {
                        List<ForkEvent> page = new ArrayList<>(16);
                        try (PreparedStatement read = connection.prepareStatement(
                                "SELECT sequence_no,event_type,payload_json,id FROM aster_session_event "
                                        + "WHERE tenant_id=? AND session_id=? AND sequence_no>? AND sequence_no<=? "
                                        + "ORDER BY sequence_no LIMIT 16")) {
                            read.setString(1, tenant); read.setString(2, conversationId);
                            read.setLong(3, cursor); read.setLong(4, end);
                            try (var rows = read.executeQuery()) {
                                while (rows.next()) page.add(new ForkEvent(rows.getLong(1), rows.getString(2), rows.getString(3), rows.getString(4)));
                            }
                        }
                        if (page.isEmpty()) throw new IllegalStateException("source event stream changed during fork");
                        for (ForkEvent event : page) {
                            cursor = event.sequence();
                            if (SessionEventTypes.CREATED.equals(event.type()) || SessionEventTypes.DELETED.equals(event.type()))
                                throw new IllegalStateException("source lifecycle changed during fork");
                            if (beforeEventId != null && SessionEventTypes.SUMMARY_UPDATED.equals(event.type())
                                    && objectMapper.readTree(event.payload()).path("coveredMessageCount").asInt(0) > copiedMessages)
                                throw new IllegalStateException("summary exceeds the anchored history");
                            if (SessionEventTypes.USER_MESSAGE.equals(event.type())
                                    || SessionEventTypes.ASSISTANT_MESSAGE.equals(event.type())
                                    || SessionEventTypes.TOOL_MESSAGE.equals(event.type())) copiedMessages++;
                            if (!SessionEventTypes.RENAMED.equals(event.type())) {
                                String payload = event.payload();
                                if (includeQuestion && SessionEventTypes.USER_MESSAGE.equals(event.type())) {
                                    var json = objectMapper.readTree(payload);
                                    payload = objectMapper.writeValueAsString(SessionEventCodec.copyWithMessageOrigin(json,
                                            SessionEventCodec.messageOrigin(json, conversationId, event.id())));
                                }
                                addForkEvent(insert, target, tenant, ++targetSequence, event.type(), payload);
                            }
                        }
                        insert.executeBatch();
                    }
                }
                String questionEventId = null;
                if (includeQuestion) {
                    try (PreparedStatement insert = connection.prepareStatement(insertSql)) {
                        questionEventId = addForkEvent(insert, target, tenant, ++targetSequence,
                                SessionEventTypes.USER_MESSAGE,
                                objectMapper.writeValueAsString(SessionEventCodec.copyWithMessageOrigin(questionPayload, questionOrigin)),
                                targetQuestionEventId);
                        insert.executeBatch();
                    }
                    try (PreparedStatement version = connection.prepareStatement(
                            "INSERT IGNORE INTO aster_retry_version "
                                    + "(tenant_id,origin_conversation_id,origin_event_id,conversation_id,question_event_id) VALUES (?,?,?,?,?)")) {
                        addRetryVersion(version, tenant, questionOrigin, questionOrigin.conversationId(), questionOrigin.eventId());
                        addRetryVersion(version, tenant, questionOrigin, conversationId, beforeEventId);
                        addRetryVersion(version, tenant, questionOrigin, target, questionEventId);
                        version.executeBatch();
                    }
                }
                if (targetSequence > 1) {
                    try (PreparedStatement update = connection.prepareStatement(
                            "UPDATE aster_session_event_head SET sequence_no=? WHERE session_id=? AND tenant_id=?")) {
                        update.setLong(1, targetSequence); update.setString(2, target); update.setString(3, tenant);
                        if (update.executeUpdate() != 1) throw new SQLException("target event head is unavailable");
                    }
                }
                connection.commit();
                return new ForkResult(target, question, questionEventId);
            } catch (Exception exception) {
                connection.rollback();
                throw exception;
            }
        }
    }

    private record ForkEvent(long sequence, String type, String payload, String id) { }

    private static String addForkEvent(PreparedStatement insert, String target, String tenant, long sequence,
                                     String type, String payload) throws SQLException {
        return addForkEvent(insert, target, tenant, sequence, type, payload, UUID.randomUUID().toString());
    }

    private static String addForkEvent(PreparedStatement insert, String target, String tenant, long sequence,
                                       String type, String payload, String eventId) throws SQLException {
        if (eventId == null || eventId.isBlank()) throw new IllegalArgumentException("retry target message ID is required");
        insert.setString(1, eventId); insert.setString(2, target); insert.setLong(3, sequence);
        insert.setString(4, type); insert.setString(5, payload); insert.setString(6, tenant);
        insert.addBatch();
        return eventId;
    }

    private static void addRetryVersion(PreparedStatement insert, String tenant, SessionEventCodec.MessageOrigin origin,
                                        String conversationId, String eventId) throws SQLException {
        insert.setString(1, tenant); insert.setString(2, origin.conversationId()); insert.setString(3, origin.eventId());
        insert.setString(4, conversationId); insert.setString(5, eventId); insert.addBatch();
    }

    @Override
    public List<RetryVersion> retryVersions(String conversationId, String eventId) throws SQLException {
        String tenant = TenantContext.get();
        try (Connection connection = connection()) {
            SessionEventCodec.MessageOrigin origin;
            try (PreparedStatement anchor = connection.prepareStatement(
                    "SELECT payload_json FROM aster_session_event WHERE tenant_id=? AND session_id=? AND id=? AND event_type=?")) {
                anchor.setString(1, tenant); anchor.setString(2, conversationId); anchor.setString(3, eventId);
                anchor.setString(4, SessionEventTypes.USER_MESSAGE);
                try (ResultSet rows = anchor.executeQuery()) {
                    if (!rows.next()) throw new IllegalArgumentException("unknown user message");
                    origin = SessionEventCodec.messageOrigin(objectMapper.readTree(rows.getString(1)), conversationId, eventId);
                }
            }
            List<RetryVersion> result = new ArrayList<>();
            try (PreparedStatement versions = connection.prepareStatement(
                    "SELECT conversation_id,question_event_id FROM aster_retry_version "
                            + "WHERE tenant_id=? AND origin_conversation_id=? AND origin_event_id=? "
                            + "ORDER BY CASE WHEN conversation_id=origin_conversation_id AND question_event_id=origin_event_id "
                            + "THEN 0 ELSE 1 END,created_at,conversation_id,question_event_id")) {
                versions.setString(1, tenant); versions.setString(2, origin.conversationId()); versions.setString(3, origin.eventId());
                try (ResultSet rows = versions.executeQuery()) {
                    while (rows.next()) result.add(new RetryVersion(rows.getString(1), rows.getString(2)));
                }
            }
            return result.isEmpty() ? List.of(new RetryVersion(conversationId, eventId)) : List.copyOf(result);
        }
    }

    @Override
    public boolean exists(String conversationId) throws SQLException {
        SessionEventProjection.Snapshot snapshot = projection(conversationId);
        return snapshot.updatedAt() != null && !snapshot.deleted();
    }

    @Override
    public boolean sourceExists(String conversationId) throws SQLException {
        return sourceIdentity(conversationId) != null;
    }

    @Override
    public SourceIdentity sourceIdentity(String conversationId) throws SQLException {
        try (Connection connection = connection()) { return sourceIdentity(connection, conversationId); }
    }

    private SourceIdentity sourceIdentity(Connection connection, String conversationId) throws SQLException {
        // Match the event log's own session-id lookup semantics. Legacy conversation and event
        // tables can have different collations, so comparing their ID columns directly fails.
        String sql = "SELECT c.workspace_id, c.owner_user_id, c.visibility, "
                + "(SELECT e.id FROM aster_session_event e WHERE e.session_id=? AND e.tenant_id=c.tenant_id "
                + "AND e.event_type IN (?,?) ORDER BY e.sequence_no DESC LIMIT 1) AS lifecycle_id, "
                + "(SELECT e.event_type FROM aster_session_event e WHERE e.session_id=? AND e.tenant_id=c.tenant_id "
                + "AND e.event_type IN (?,?) ORDER BY e.sequence_no DESC LIMIT 1) AS lifecycle_type, "
                + "(SELECT e.id FROM aster_session_event e WHERE e.session_id=? AND e.tenant_id=c.tenant_id "
                + "ORDER BY e.sequence_no ASC LIMIT 1) AS first_id "
                + "FROM aster_conversation c WHERE c.id=? AND c.tenant_id=? AND c.retired=0";
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, conversationId);
            statement.setString(2, SessionEventTypes.CREATED);
            statement.setString(3, SessionEventTypes.DELETED);
            statement.setString(4, conversationId);
            statement.setString(5, SessionEventTypes.CREATED);
            statement.setString(6, SessionEventTypes.DELETED);
            statement.setString(7, conversationId);
            statement.setString(8, conversationId);
            statement.setString(9, TenantContext.get());
            try (ResultSet rows = statement.executeQuery()) {
                if (!rows.next() || SessionEventTypes.DELETED.equals(rows.getString("lifecycle_type"))) return null;
                String generation = rows.getString("lifecycle_id");
                if (generation == null) generation = rows.getString("first_id");
                return generation == null ? null : new SourceIdentity(
                        rows.getString("workspace_id"), generation,
                        rows.getString("owner_user_id"), rows.getString("visibility"));
            }
        }
    }

    @Override
    public ConversationSummary loadSummary(String conversationId) throws SQLException {
        try (Connection connection = connection()) { return loadSummary(connection, conversationId); }
    }

    @Override
    public void saveSummary(String conversationId, ConversationSummary summary) throws Exception {
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try {
                if (!lockActiveConversation(connection, conversationId))
                    throw new IllegalArgumentException("unknown conversation: " + conversationId);
                if (isDeleted(connection, conversationId))
                    throw new IllegalStateException("conversation is deleted: " + conversationId);
                eventLog.append(connection, conversationId, SessionEventTypes.SUMMARY_UPDATED,
                        objectMapper.createObjectNode().put("content", summary.content())
                                .put("coveredMessageCount", summary.coveredMessageCount()));
                connection.commit();
            } catch (Exception exception) {
                connection.rollback();
                throw exception;
            }
        }
    }

    @Override
    public boolean saveSummaryIfNewer(String conversationId, ConversationSummary summary) throws Exception {
        return saveSummaryIfNewerInternal(conversationId, summary, null, false);
    }

    @Override
    public boolean saveSummaryIfNewer(String conversationId, ConversationSummary summary,
                                      SourceIdentity expected) throws Exception {
        return saveSummaryIfNewerInternal(conversationId, summary, expected, true);
    }

    private boolean saveSummaryIfNewerInternal(String conversationId, ConversationSummary summary,
                                              SourceIdentity expected, boolean checkIdentity) throws Exception {
        try (Connection connection = connection()) {
            connection.setAutoCommit(false);
            try (PreparedStatement stmt = connection.prepareStatement(
                    "SELECT 1 FROM aster_conversation WHERE id=? AND tenant_id=? AND retired=0 FOR UPDATE")) {
                stmt.setString(1, conversationId);
                stmt.setString(2, TenantContext.get());
                try (ResultSet rows = stmt.executeQuery()) {
                    if (!rows.next()) throw new IllegalArgumentException("unknown conversation: " + conversationId);
                }
                if (isDeleted(connection, conversationId))
                    throw new IllegalStateException("conversation is deleted: " + conversationId);
                if (checkIdentity && !java.util.Objects.equals(expected, sourceIdentity(connection, conversationId)))
                    throw new IllegalStateException("conversation changed during compaction; retry");
                ConversationSummary current = loadSummary(connection, conversationId);
                if (current != null && current.coveredMessageCount() >= summary.coveredMessageCount()) {
                    connection.commit();
                    return false;
                }
                eventLog.append(connection, conversationId, SessionEventTypes.SUMMARY_UPDATED,
                        objectMapper.createObjectNode().put("content", summary.content())
                                .put("coveredMessageCount", summary.coveredMessageCount()));
                connection.commit();
                return true;
            } catch (Exception exception) {
                connection.rollback();
                throw exception;
            }
        }
    }

    /** Reads summary and lifecycle events in bounded pages, without loading message payloads. */
    private ConversationSummary loadSummary(Connection connection, String conversationId) throws SQLException {
        long cursor = 0;
        boolean deleted = false;
        ConversationSummary summary = null;
        String sql = "SELECT sequence_no,event_type,payload_json FROM aster_session_event "
                + "WHERE session_id=? AND tenant_id=? AND sequence_no>? AND event_type IN (?,?,?) "
                + "ORDER BY sequence_no LIMIT 16";
        while (true) {
            int count = 0;
            try (PreparedStatement statement = connection.prepareStatement(sql)) {
                statement.setString(1, conversationId);
                statement.setString(2, TenantContext.get());
                statement.setLong(3, cursor);
                statement.setString(4, SessionEventTypes.CREATED);
                statement.setString(5, SessionEventTypes.DELETED);
                statement.setString(6, SessionEventTypes.SUMMARY_UPDATED);
                try (ResultSet rows = statement.executeQuery()) {
                    while (rows.next()) {
                        count++;
                        cursor = rows.getLong(1);
                        String type = rows.getString(2);
                        if (SessionEventTypes.CREATED.equals(type)) { summary = null; deleted = false; }
                        else if (SessionEventTypes.DELETED.equals(type)) { summary = null; deleted = true; }
                        else if (!deleted) {
                            var payload = objectMapper.readTree(rows.getString(3));
                            int covered = payload.path("coveredMessageCount").asInt(0);
                            if (summary == null || covered >= summary.coveredMessageCount())
                                summary = new ConversationSummary(payload.path("content").asString(""), covered);
                        }
                    }
                }
            }
            if (count < 16) return summary;
        }
    }

    private boolean conversationExists(Connection connection, String conversationId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT 1 FROM aster_conversation WHERE id=? AND tenant_id=?")) {
            statement.setString(1, conversationId);
            statement.setString(2, TenantContext.get());
            try (ResultSet rows = statement.executeQuery()) { return rows.next(); }
        }
    }

    private boolean lockActiveConversation(Connection connection, String conversationId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT 1 FROM aster_conversation WHERE id=? AND tenant_id=? AND retired=0 FOR UPDATE")) {
            statement.setString(1, conversationId);
            statement.setString(2, TenantContext.get());
            try (ResultSet rows = statement.executeQuery()) { return rows.next(); }
        }
    }

    private boolean isRetired(Connection connection, String conversationId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT retired FROM aster_conversation WHERE id=? AND tenant_id=?")) {
            statement.setString(1, conversationId);
            statement.setString(2, TenantContext.get());
            try (ResultSet rows = statement.executeQuery()) { return !rows.next() || rows.getBoolean(1); }
        }
    }

    private boolean isDeleted(Connection connection, String conversationId) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT 1 FROM aster_session_event WHERE session_id=? AND event_type=? AND tenant_id=? LIMIT 1")) {
            statement.setString(1, conversationId);
            statement.setString(2, SessionEventTypes.DELETED);
            statement.setString(3, TenantContext.get());
            try (ResultSet rows = statement.executeQuery()) { return rows.next(); }
        }
    }

    private SessionEventProjection.Snapshot projection(String conversationId) throws SQLException {
        try {
            return SessionEventProjection.project(eventLog.read(conversationId));
        } catch (Exception exception) {
            throw sqlException("failed to project session events", exception);
        }
    }

    private void ensureSchema() {
        try (Connection connection = connection();
             PreparedStatement statement = connection.prepareStatement(
                     "CREATE TABLE IF NOT EXISTS aster_conversation ("
                             + "id CHAR(36) NOT NULL PRIMARY KEY, title VARCHAR(255) NOT NULL, "
                             + "tenant_id VARCHAR(128) NOT NULL DEFAULT 'default', "
                             + "created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3), "
                             + "updated_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) "
                             + "ON UPDATE CURRENT_TIMESTAMP(3), workspace_id VARCHAR(64) NULL, "
                             + "retired BOOLEAN NOT NULL DEFAULT FALSE, "
                             + "INDEX idx_aster_conversation_workspace (tenant_id, workspace_id)) "
                             + "ENGINE=InnoDB DEFAULT CHARSET=utf8mb4")) {
            statement.executeUpdate();
            try (PreparedStatement alter = connection.prepareStatement(
                    "ALTER TABLE aster_conversation ADD COLUMN IF NOT EXISTS summary_text LONGTEXT NULL")) {
                alter.executeUpdate();
            }
            try (PreparedStatement alter = connection.prepareStatement(
                    "ALTER TABLE aster_conversation ADD COLUMN IF NOT EXISTS summary_message_count INT NOT NULL DEFAULT 0")) {
                alter.executeUpdate();
            }
            try (PreparedStatement alter = connection.prepareStatement(
                    "ALTER TABLE aster_conversation ADD COLUMN IF NOT EXISTS tenant_id VARCHAR(128) NOT NULL DEFAULT 'default'")) {
                alter.executeUpdate();
            }
            try (PreparedStatement alter = connection.prepareStatement(
                    "ALTER TABLE aster_conversation ADD COLUMN IF NOT EXISTS workspace_id VARCHAR(64) NULL")) {
                alter.executeUpdate();
            }
            try (PreparedStatement alter = connection.prepareStatement(
                    "ALTER TABLE aster_conversation ADD COLUMN IF NOT EXISTS retired BOOLEAN NOT NULL DEFAULT FALSE")) {
                alter.executeUpdate();
            }
            try (PreparedStatement alter = connection.prepareStatement(
                    "ALTER TABLE aster_conversation ADD COLUMN IF NOT EXISTS owner_user_id VARCHAR(128) NULL")) {
                alter.executeUpdate();
            }
            try (PreparedStatement alter = connection.prepareStatement(
                    "ALTER TABLE aster_conversation ADD COLUMN IF NOT EXISTS visibility VARCHAR(16) NOT NULL DEFAULT 'WORKSPACE'")) {
                alter.executeUpdate();
            }
            try (PreparedStatement alter = connection.prepareStatement(
                    "ALTER TABLE aster_conversation ADD INDEX IF NOT EXISTS idx_aster_conversation_owner (tenant_id, owner_user_id)")) {
                alter.executeUpdate();
            }
            try (PreparedStatement alter = connection.prepareStatement(
                    "ALTER TABLE aster_conversation ADD INDEX IF NOT EXISTS idx_aster_conversation_workspace (tenant_id, workspace_id)")) {
                alter.executeUpdate();
            }
            try (PreparedStatement alter = connection.prepareStatement(
                    "ALTER TABLE aster_conversation ADD INDEX IF NOT EXISTS idx_aster_conversation_tenant (tenant_id, updated_at)")) {
                alter.executeUpdate();
            }
            try (PreparedStatement retryVersions = connection.prepareStatement(
                    "CREATE TABLE IF NOT EXISTS aster_retry_version ("
                            + "tenant_id VARCHAR(128) CHARACTER SET utf8mb4 COLLATE utf8mb4_nopad_bin NOT NULL, "
                            + "origin_conversation_id CHAR(36) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL, "
                            + "origin_event_id CHAR(36) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL, "
                            + "conversation_id CHAR(36) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL, "
                            + "question_event_id CHAR(36) CHARACTER SET utf8mb4 COLLATE utf8mb4_bin NOT NULL, "
                            + "created_at TIMESTAMP(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3), "
                            + "PRIMARY KEY (tenant_id,origin_conversation_id,origin_event_id,conversation_id,question_event_id), "
                            + "INDEX idx_aster_retry_version_conversation (tenant_id,conversation_id,question_event_id)) "
                            + "ENGINE=InnoDB DEFAULT CHARSET=utf8mb4")) {
                retryVersions.executeUpdate();
            }
        } catch (SQLException exception) {
            throw new IllegalStateException("failed to initialize conversation schema", exception);
        }
    }

    private Connection connection() throws SQLException {
        return io.github.git13166956007.aster.persistence.MariaDbConnectionPool.getConnection(jdbcUrl, username, password);
    }

    private static String workspaceId(Connection connection, String conversationId, String tenant)
            throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement(
                "SELECT workspace_id FROM aster_conversation WHERE id=? AND tenant_id=? AND retired=0")) {
            statement.setString(1, conversationId);
            statement.setString(2, tenant);
            try (ResultSet rows = statement.executeQuery()) {
                return rows.next() ? rows.getString(1) : null;
            }
        }
    }

    private static SQLException sqlException(String message, Exception cause) {
        SQLException exception = new SQLException(message);
        exception.initCause(cause);
        return exception;
    }

    private static String shorten(String title) {
        if (title == null || title.trim().isEmpty()) return "New conversation";
        String value = title.trim();
        return value.length() <= 255 ? value : value.substring(0, 255);
    }
}
