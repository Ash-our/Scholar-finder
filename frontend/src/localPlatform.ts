export const dockerUrl = "http://127.0.0.1:8080/";

export function isLinuxDesktop() {
  return /Linux/i.test(navigator.userAgent) && !/Android/i.test(navigator.userAgent);
}
