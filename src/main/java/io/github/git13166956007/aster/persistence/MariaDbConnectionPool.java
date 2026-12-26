package io.github.git13166956007.aster.persistence;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

/**
 * Lightweight bounded JDBC connection pool shared across MariaDB stores.
 * Reuses idle connections via a dynamic proxy that returns connections to the pool on close().
 */
public final class MariaDbConnectionPool {
    private static final int MAX_IDLE_PER_POOL = 16;
    private static final long MAX_IDLE_NANOS = TimeUnit.MINUTES.toNanos(5);
    private static final long VALIDATE_AFTER_NANOS = TimeUnit.SECONDS.toNanos(30);
    private static final ConcurrentHashMap<PoolKey, Pool> POOLS = new ConcurrentHashMap<>();

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(MariaDbConnectionPool::closeAll, "aster-db-pool-shutdown"));
    }

    private MariaDbConnectionPool() { }

    public static Connection getConnection(String jdbcUrl, String username, String password) throws SQLException {
        PoolKey key = new PoolKey(jdbcUrl, username, password);
        Pool pool = POOLS.computeIfAbsent(key, ignored -> new Pool());
        Connection raw = borrowRaw(pool, jdbcUrl, username, password);
        return wrap(pool, raw);
    }

    public static void closeAll() {
        for (Pool pool : POOLS.values()) {
            PooledEntry entry;
            while ((entry = pool.idle.poll()) != null) {
                closeQuietly(entry.raw());
            }
        }
        POOLS.clear();
    }

    private static Connection borrowRaw(Pool pool, String jdbcUrl, String username, String password)
            throws SQLException {
        long now = System.nanoTime();
        PooledEntry entry;
        while ((entry = pool.idle.poll()) != null) {
            Connection raw = entry.raw();
            long idleNanos = now - entry.lastUsedNanos();
            if (idleNanos > MAX_IDLE_NANOS) {
                closeQuietly(raw);
                continue;
            }
            try {
                if (raw.isClosed()) continue;
                if (idleNanos > VALIDATE_AFTER_NANOS && !raw.isValid(1)) {
                    closeQuietly(raw);
                    continue;
                }
                return raw;
            } catch (SQLException ignored) {
                closeQuietly(raw);
            }
        }
        return DriverManager.getConnection(jdbcUrl, username, password);
    }

    private static Connection wrap(Pool pool, Connection raw) {
        final boolean[] closed = new boolean[] { false };
        return (Connection) Proxy.newProxyInstance(
                MariaDbConnectionPool.class.getClassLoader(),
                new Class<?>[] { Connection.class },
                (proxy, method, args) -> {
                    String name = method.getName();
                    int argCount = args == null ? 0 : args.length;
                    if ("close".equals(name) && argCount == 0) {
                        if (closed[0]) return null;
                        closed[0] = true;
                        release(pool, raw);
                        return null;
                    }
                    if ("isClosed".equals(name) && argCount == 0) {
                        return closed[0] || raw.isClosed();
                    }
                    if ("unwrap".equals(name) && argCount == 1 && args[0] == Connection.class) {
                        return proxy;
                    }
                    if ("isWrapperFor".equals(name) && argCount == 1 && args[0] == Connection.class) {
                        return true;
                    }
                    if ("toString".equals(name) && argCount == 0) {
                        return "PooledConnection(" + raw + ")";
                    }
                    if ("equals".equals(name) && argCount == 1) {
                        return proxy == args[0];
                    }
                    if ("hashCode".equals(name) && argCount == 0) {
                        return System.identityHashCode(proxy);
                    }
                    if (closed[0]) {
                        throw new SQLException("Connection is closed");
                    }
                    try {
                        return method.invoke(raw, args);
                    } catch (InvocationTargetException exception) {
                        Throwable cause = exception.getCause();
                        if (cause != null) throw cause;
                        throw exception;
                    }
                });
    }

    private static void release(Pool pool, Connection raw) {
        try {
            if (raw.isClosed()) return;
            if (!raw.getAutoCommit()) {
                raw.rollback();
                raw.setAutoCommit(true);
            }
            if (!pool.idle.offer(new PooledEntry(raw, System.nanoTime()))) {
                closeQuietly(raw);
            }
        } catch (Exception ignored) {
            closeQuietly(raw);
        }
    }

    private static void closeQuietly(Connection raw) {
        try {
            raw.close();
        } catch (Exception ignored) {
            // Best-effort cleanup.
        }
    }

    private record PoolKey(String jdbcUrl, String username, String password) { }

    private record PooledEntry(Connection raw, long lastUsedNanos) { }

    private static final class Pool {
        final ArrayBlockingQueue<PooledEntry> idle = new ArrayBlockingQueue<>(MAX_IDLE_PER_POOL);
    }
}
