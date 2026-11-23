import { createPortal } from "react-dom";
import { useEffect, useState, type MouseEvent, type ReactNode } from "react";

/**
 * Renders a full-screen layer at the end of <body>.
 * Needed because a `position: fixed` child is trapped by any ancestor that
 * uses backdrop-blur / transform / filter (e.g. the Discussions header).
 */
export function Overlay({ className = "", onClick, children }: { className?: string; onClick?: (e: MouseEvent<HTMLDivElement>) => void; children: ReactNode }) {
  const [host, setHost] = useState<HTMLElement | null>(null);

  useEffect(() => {
    setHost(document.body);
  }, []);

  if (!host) return null;
  return createPortal(<div className={className} onClick={onClick}>{children}</div>, host);
}
