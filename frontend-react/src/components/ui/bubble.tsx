import type { ComponentProps } from "react";
import { cn } from "@/lib/utils";

export function Bubble({ align = "start", className, ...props }: ComponentProps<"div"> & { align?: "start" | "end" }) {
  return <div data-slot="bubble" className={cn("w-fit max-w-[85%] overflow-hidden rounded-2xl bg-secondary text-secondary-foreground",
    align === "end" && "ml-auto", className)} {...props} />;
}

export function BubbleContent({ className, ...props }: ComponentProps<"div">) {
  return <div data-slot="bubble-content" className={cn("min-w-0 break-words px-4 py-3 text-sm", className)} {...props} />;
}
