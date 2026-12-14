import { useEffect, useState } from "react";
import { Download, ExternalLink, Terminal } from "lucide-react";

export function LocalSetup() {
  const [launcherAvailable, setLauncherAvailable] = useState<boolean | null>(
    null,
  );
  useEffect(() => {
    const controller = new AbortController();
    fetch("/downloads/windows-launcher.json", { signal: controller.signal })
      .then(async (response) => {
        if (!response.ok) return false;
        const manifest: { available?: boolean } = await response.json();
        return manifest.available === true;
      })
      .then((available) => {
        if (!controller.signal.aborted) setLauncherAvailable(available);
      })
      .catch(() => {
        if (!controller.signal.aborted) setLauncherAvailable(false);
      });
    return () => controller.abort();
  }, []);

  return (
    <main className="local-setup" id="download">
      <h1>شغّل خريطة المنح على جهازك</h1>
      {launcherAvailable ? (
        <>
          <p>
            نزّل المشغّل وافتحه، ثم وافق على بدء الإعداد. سيفتح التطبيق تلقائيًا
            عندما يصبح جاهزًا. بعدها يمكنك تشغيل البث من الموقع، وسيتحقق المشغّل
            من التحديثات تلقائيًا.
          </p>
          <a
            className="button primary"
            href="/downloads/scholar-finder-windows.exe"
            download
          >
            <Download size={19} />
            تحميل مشغّل Windows
          </a>
          <p className="local-setup-note">
            لأجهزة Windows بمعمارية x64. يحتاج الإعداد الأول إلى الإنترنت و4
            غيغابايت من المساحة الفارغة، وقد يستغرق عدة دقائق.
          </p>
          <p className="local-setup-note">
            المشغّل غير موقّع رقميًا. إذا منع جهازك تشغيله، استخدم طريقة التشغيل
            اليدوية أدناه.
          </p>
        </>
      ) : launcherAvailable === null ? (
        <p role="status">جارٍ التحقق من توفر المشغّل…</p>
      ) : (
        <p>يمكنك تنزيل ملفات المشروع واتباع خطوات التشغيل اليدوي على جهازك.</p>
      )}
      <p className="local-setup-note">
        عند الانتهاء اختر «حفظ وإيقاف» لحفظ الفهرس. تنشر الأجهزة المعتمدة
        المنح ونشاط المصادر للجميع. إغلاق التبويب وحده لا يوقف الخدمات.
      </p>
      <p className="local-open">
        <a href="http://127.0.0.1:8000/" target="_blank" rel="noreferrer">
          افتح التطبيق إذا كان يعمل بالفعل <ExternalLink size={15} />
        </a>
      </p>
      <details
        className="local-advanced"
        open={launcherAvailable === false ? true : undefined}
      >
        <summary>التشغيل اليدوي والملفات المصدرية</summary>
        <a
          className="button outline"
          href="/downloads/scholar-finder.zip"
          download
        >
          <Download size={19} />
          تحميل ملفات المشروع (ZIP)
        </a>
        <section className="local-steps" aria-label="خطوات التشغيل اليدوي">
          <div>
            <h2>
              <Terminal size={19} /> Windows
            </h2>
            <p>
              ثبّت Node.js 24 وPowerShell 7، ثم فك الضغط وافتح PowerShell داخل
              مجلد المشروع. يحتاج الإعداد الأول إلى الإنترنت.
            </p>
            <pre dir="ltr">
              <code>
                {".\\scripts\\Setup-Project.ps1\n.\\scripts\\Start-Project.ps1"}
              </code>
            </pre>
            <a href="http://127.0.0.1:8000/" target="_blank" rel="noreferrer">
              افتح النسخة المحلية بعد التشغيل <ExternalLink size={15} />
            </a>
          </div>
          <div>
            <h2>
              <Terminal size={19} /> Docker Compose
            </h2>
            <p>
              بعد تثبيت Docker مع Compose، افتح الطرفية داخل مجلد المشروع وشغّل
              الأمر التالي.
            </p>
            <pre dir="ltr">
              <code>docker compose up --build -d</code>
            </pre>
            <a href="http://127.0.0.1:8080/" target="_blank" rel="noreferrer">
              افتح نسخة Docker بعد التشغيل <ExternalLink size={15} />
            </a>
          </div>
        </section>
      </details>
      <p>
        <a href="#saved">العودة إلى الفهرس المحفوظ</a>
      </p>
    </main>
  );
}
