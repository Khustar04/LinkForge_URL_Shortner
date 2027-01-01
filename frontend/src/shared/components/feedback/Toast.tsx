import {
  createContext,
  useCallback,
  useContext,
  useEffect,
  useRef,
  useState,
  type ReactNode,
} from "react";
import { Alert, type Tone } from "./Notice";

type Message = {
  tone: Tone;
  message: string;
  duration?: number;
  replaceKey?: string;
};
type Item = Message & { id: number };
const Context = createContext<((message: Message) => void) | null>(null);
export function useToast() {
  const notify = useContext(Context);
  if (!notify) throw Error("ToastProvider required");
  return notify;
}
function Toast({
  item,
  dismiss,
}: {
  item: Item;
  dismiss: (id: number) => void;
}) {
  const [hover, setHover] = useState(false),
    [focused, setFocused] = useState(false);
  const remaining = useRef(item.duration ?? 5000);
  useEffect(() => {
    if (hover || focused || remaining.current <= 0) return;
    const start = performance.now();
    const timer = setTimeout(() => dismiss(item.id), remaining.current);
    return () => {
      clearTimeout(timer);
      remaining.current = Math.max(
        1,
        remaining.current - (performance.now() - start),
      );
    };
  }, [hover, focused, item.id, dismiss]);
  return (
    <div
      className="lf-toast pointer-events-auto rounded-md shadow-floating"
      onMouseEnter={() => setHover(true)}
      onMouseLeave={() => setHover(false)}
      onFocus={() => setFocused(true)}
      onBlur={() => setFocused(false)}
    >
      <Alert
        tone={item.tone}
        title={item.message}
        announce={false}
        onDismiss={() => dismiss(item.id)}
      />
    </div>
  );
}

export function ToastProvider({ children }: { children: ReactNode }) {
  const next = useRef(0);
  const [items, setItems] = useState<Item[]>([]);
  const dismiss = useCallback(
    (id: number) => setItems((list) => list.filter((item) => item.id !== id)),
    [],
  );
  const notify = useCallback((message: Message) => {
    const item = { ...message, id: ++next.current };
    setItems((list) => {
      if (item.replaceKey) {
        const others = list.filter((t) => t.replaceKey !== item.replaceKey);
        return [...others.slice(-2), item];
      }
      return list.some(
        (t) => t.message === item.message && t.tone === item.tone,
      )
        ? list
        : [...list.slice(-2), item];
    });
  }, []);
  return (
    <Context.Provider value={notify}>
      {children}
      <div
        aria-label="Notifications"
        role="region"
        className="pointer-events-none fixed inset-x-3 bottom-3 z-40 max-h-[60dvh] space-y-3 overflow-auto p-2 sm:left-auto sm:w-96"
      >
        {[false, true].map((urgent) => (
          <div
            key={String(urgent)}
            aria-live={urgent ? "assertive" : "polite"}
            aria-relevant="additions"
            className="space-y-3"
          >
            {items
              .filter((item) => (item.tone === "error") === urgent)
              .map((item) => (
                <Toast key={item.id} item={item} dismiss={dismiss} />
              ))}
          </div>
        ))}
      </div>
    </Context.Provider>
  );
}
