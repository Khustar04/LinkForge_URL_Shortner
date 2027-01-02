import { useRef } from "react";
import { useToast } from "../components/feedback/Toast";

export function useCopyLink() {
  const notify = useToast();
  const writing = useRef(false);
  return async (url: string) => {
    if (writing.current) return;
    writing.current = true;
    try {
      // Call directly from the activation event. Missing clipboard access also fails here.
      await navigator.clipboard.writeText(url);
    } catch {
      notify({
        replaceKey: "clipboard",
        tone: "error",
        message: "Couldn’t copy link. Select the URL and copy it manually.",
      });
      return;
    } finally {
      writing.current = false;
    }
    notify({
      replaceKey: "clipboard",
      tone: "success",
      message: "Link copied",
    });
  };
}
