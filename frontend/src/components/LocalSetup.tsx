import { Download, ExternalLink, Terminal } from "lucide-react";

export function LocalSetup() {
  return (
    <main className="local-setup" id="download">
      <h1>تشغيل خريطة المنح محليًا</h1>
      <p>
        شغّل جامع المنح وKafka وSpark وMongoDB على جهازك، ثم افتح النسخة المحلية
        في المتصفّح.
      </p>
      <a
        className="button primary"
        href="/downloads/scholar-finder.zip"
        download
      >
        <Download size={19} />
        تحميل ملفات المشروع (ZIP)
      </a>
      <section className="local-steps" aria-label="خطوات التشغيل">
        <div>
          <h2>
            <Terminal size={19} /> Windows
          </h2>
          <p>
            ثبّت Node.js 24 وPowerShell 7، ثم فك الضغط وافتح PowerShell داخل مجلد
            المشروع. يحتاج الإعداد الأول إلى الإنترنت.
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
      <p>
        يحتفظ التشغيل المحلي بالبيانات على جهازك. يتولى مالك الموقع نشر الفهارس
        المعتمدة.
      </p>
      <a href="#explore">العودة إلى الفهرس المحفوظ</a>
    </main>
  );
}
