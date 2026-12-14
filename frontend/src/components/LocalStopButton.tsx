import { useRef, useState } from "react";
import { Power } from "lucide-react";

export type CatalogueStatus =
  | "published"
  | "saved"
  | "failed"
  | "pending"
  | "skipped";

async function waitForLocalStop() {
  const deadline = Date.now() + 30_000;
  let unreachable = 0;
  while (Date.now() < deadline) {
    await new Promise((resolve) => window.setTimeout(resolve, 500));
    const signal = AbortSignal.timeout(5_000);
    try {
      await fetch("/api/health", {
        cache: "no-store",
        mode: "same-origin",
        signal,
      });
      unreachable = 0;
    } catch {
      // A slow response is not proof that the API has stopped.
      unreachable = signal.aborted ? 0 : unreachable + 1;
      if (unreachable === 2) return true;
    }
  }
  return false;
}

export function LocalStopButton({
  onStopped,
}: {
  onStopped: (catalogue: CatalogueStatus, device?: string) => void;
}) {
  const dialog = useRef<HTMLDialogElement>(null);
  const requestInProgress = useRef(false);
  const [progress, setProgress] = useState("");
  const [error, setError] = useState("");

  async function stop() {
    if (requestInProgress.current) return;
    requestInProgress.current = true;
    dialog.current?.close();
    setProgress("جارٍ الحفظ…");
    setError("");
    try {
      const response = await fetch("/api/local/stop", {
        method: "POST",
        headers: { "X-ScholarFinder-Action": "stop" },
        mode: "same-origin",
        cache: "no-store",
        signal: AbortSignal.timeout(20_000),
      });
      if (response.status !== 202) {
        setError("تعذّر إيقاف النسخة المحلية. حاول مرة أخرى.");
        dialog.current?.showModal();
        return;
      }
      setProgress("جارٍ الإيقاف…");
      const { catalogue = "skipped", device } = await response.json();
      if (await waitForLocalStop()) onStopped(catalogue, device);
      else setError("لم نتمكّن من تأكيد الإيقاف. حاول مرة أخرى.");
    } catch {
      setError("تعذّر تأكيد إيقاف النسخة المحلية. حاول مرة أخرى.");
      dialog.current?.showModal();
    } finally {
      requestInProgress.current = false;
      setProgress("");
    }
  }

  return (
    <>
      <button
        className="button local-stop-button"
        type="button"
        aria-label={
          progress || (error ? "إعادة المحاولة" : "إيقاف النسخة المحلية")
        }
        disabled={!!progress}
        title={error || undefined}
        onClick={() => dialog.current?.showModal()}
      >
        <Power size={18} aria-hidden="true" />
        <span role="status">
          {progress || (error ? "إعادة المحاولة" : "إيقاف")}
        </span>
      </button>
      <dialog
        ref={dialog}
        className="local-stop-dialog"
        aria-labelledby="local-stop-title"
        aria-describedby="local-stop-description"
      >
        <h2 id="local-stop-title">إيقاف النسخة المحلية؟</h2>
        <p id="local-stop-description">
          سنحفظ الفهرس على جهازك قبل الإيقاف. إذا كان جهازك معتمدًا، سنحدّث
          الفهرس العام ونشاط المصادر للجميع. لن نرسل ملفّك الشخصي.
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
            onClick={() => dialog.current?.close()}
          >
            إلغاء
          </button>
          <button
            className="button local-stop-confirm"
            type="button"
            onClick={stop}
            disabled={!!progress}
          >
            حفظ وإيقاف
          </button>
        </div>
      </dialog>
    </>
  );
}
