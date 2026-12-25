import type { ComponentProps } from "react";
import { cn } from "@/lib/utils";

export function Message({ align = "start", className, ...props }: ComponentProps<"div"> & { align?: "start" | "end" }) {
  return <div data-slot="message" data-align={align}
    className={cn("flex w-full min-w-0 flex-col gap-2", align === "end" && "items-end", className)} {...props} />;
}

export function MessageContent({ className, ...props }: ComponentProps<"div">) {
  return <div data-slot="message-content" className={cn("min-w-0 max-w-full text-sm", className)} {...props} />;
}

export function MessageFooter({ className, ...props }: ComponentProps<"div">) {
  return <div data-slot="message-footer" className={cn("flex items-center gap-1 text-muted-foreground", className)} {...props} />;
}
