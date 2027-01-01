export function createSession(onReset: () => void, now = Date.now) {
  let token: string | undefined,
    expires = 0,
    epoch = 0,
    controller = new AbortController();
  let timer: ReturnType<typeof setTimeout> | undefined;
  const listeners = new Set<() => void>();
  function transition(next?: string, ttl = 0) {
    clearTimeout(timer);
    const old = controller;
    controller = new AbortController();
    token = next;
    expires = now() + ttl;
    epoch++;
    old.abort();
    onReset();
    listeners.forEach((fn) => fn());
  }
  function expire() {
    if (token && now() >= expires) transition();
  }
  function schedule() {
    expire();
    if (token)
      timer = setTimeout(schedule, Math.min(expires - now(), 2147483647));
  }
  return {
    subscribe(fn: () => void) {
      listeners.add(fn);
      return () => {
        listeners.delete(fn);
      };
    },
    snapshot: () => epoch,
    active: () => Boolean(token) && now() < expires,
    establish(access: string, seconds: number) {
      if (
        !/^[A-Za-z0-9._~-]+$/.test(access) ||
        !Number.isSafeInteger(seconds) ||
        seconds <= 0
      )
        throw Error("Invalid session");
      transition(access, seconds * 1000);
      schedule();
    },
    clear: () => transition(),
    credentials() {
      expire();
      return { token, epoch, signal: controller.signal };
    },
    invalidate(id: number) {
      if (epoch === id) transition();
    },
  };
}
