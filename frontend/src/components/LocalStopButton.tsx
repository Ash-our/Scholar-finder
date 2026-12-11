import { useRef, useState } from "react";
import { Power } from "lucide-react";

async function waitForLocalStop() {
  const deadline = Date.now() + 75_000;
  let unreachable = 0;
  while (Date.now() < deadline) {
    await new Promise((resolve) => window.setTimeout(resolve, 500));
    try {
      await fetch("/api/meta", {
        cache: "no-store",
        mode: "same-origin",
        signal: AbortSignal.timeout(2000),
      });
      unreachable = 0;
    } catch (reason) {
      if (reason instanceof TypeError && ++unreachable === 2) return true;
      if (!(reason instanceof TypeError)) unreachable = 0;
    }
  }
  return false;
}

export function LocalStopButton({ onStopped }: { onStopped: () => void }) {
  const dialog = useRef<HTMLDialogElement>(null);
  const requestInProgress = useRef(false);
  const [stopping, setStopping] = useState(false);
  const [error, setError] = useState("");

  async function stop() {
    if (requestInProgress.current) return;
    requestInProgress.current = true;
    setStopping(true);
    setError("");
    try {
      const response = await fetch("/api/local/stop", {
        method: "POST",
        headers: { "X-ScholarFinder-Action": "stop" },
        mode: "same-origin",
        cache: "no-store",
        signal: AbortSignal.timeout(8000),
      });
      if (response.status !== 202 || !(await waitForLocalStop())) {
        setError("تعذّر إيقاف النسخة المحلية. حاول مرة أخرى.");
      } else {
        onStopped();
      }
    } catch {
      setError("تعذّر تأكيد إيقاف النسخة المحلية. حاول مرة أخرى.");
    } finally {
      requestInProgress.current = false;
      setStopping(false);
    }
  }

  return (
    <>
      <button
        className="button local-stop-button"
        type="button"
        aria-label="إيقاف النسخة المحلية"
        onClick={() => {
          setError("");
          dialog.current?.showModal();
        }}
      >
        <Power size={18} aria-hidden="true" />
        إيقاف
      </button>
      <dialog
        ref={dialog}
        className="local-stop-dialog"
        aria-labelledby="local-stop-title"
        aria-describedby="local-stop-description"
        onCancel={(event) => {
          if (stopping) event.preventDefault();
        }}
      >
        <h2 id="local-stop-title">إيقاف النسخة المحلية؟</h2>
        <p id="local-stop-description">
          سيتوقّف جمع المنح والبث على هذا الجهاز.
        </p>
        {error && (
          <p className="error-copy" role="alert">
            {error}
          </p>
        )}
        <div className="local-stop-dialog-actions">
          <button
            className="button outline"
            type="button"
            disabled={stopping}
            onClick={() => dialog.current?.close()}
          >
            إلغاء
          </button>
          <button
            className="button local-stop-confirm"
            type="button"
            onClick={stop}
            disabled={stopping}
          >
            {stopping ? "جارٍ الإيقاف…" : "إيقاف النسخة المحلية"}
          </button>
        </div>
        {stopping && (
          <span className="sr-only" role="status">
            جارٍ الإيقاف
          </span>
        )}
      </dialog>
    </>
  );
}
