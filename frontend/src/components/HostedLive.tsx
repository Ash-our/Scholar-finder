import { useState } from "react";

export function HostedLive() {
  const [launchRequested, setLaunchRequested] = useState(false);

  return (
    <main className="secondary-page live-page">
      <div className="page-heading">
        <h1>البث المباشر للمنح</h1>
      </div>
      <div className="catalogue-actions">
        <a
          className="button primary"
          href="scholarfinder://live"
          onClick={() => setLaunchRequested(true)}
        >
          افتح البث على جهازك
        </a>
        <a className="button outline" href="#download">
          تحميل المشغّل
        </a>
      </div>
      {launchRequested && (
        <p className="local-setup-note" role="status">
          وافق على فتح التطبيق عند طلب المتصفّح. إذا تعذّر الفتح، شغّل المشغّل
          المحدّث مرة واحدة.
        </p>
      )}
    </main>
  );
}
