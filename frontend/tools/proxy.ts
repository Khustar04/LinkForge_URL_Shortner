export function target(value = "http://127.0.0.1:8080") {
  if (!/^http:\/\/127\.0\.0\.1:(8080|18080)$/.test(value))
    throw new Error("Untrusted LF_API_ORIGIN");
  return value;
}
