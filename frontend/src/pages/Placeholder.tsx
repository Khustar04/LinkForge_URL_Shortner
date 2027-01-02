import { useEffect, useRef } from "react";
import { useParams } from "react-router";
export function Placeholder({ name }: { name: string }) {
  const { code } = useParams();
  const title = code ? name + " · " + code : name;
  const heading = useRef<HTMLHeadingElement>(null);
  useEffect(() => {
    document.title = title + " | LinkForge";
    heading.current?.focus();
  }, [title]);
  return (
    <h1 className="text-3xl font-bold" tabIndex={-1} ref={heading}>
      {title}
    </h1>
  );
}
