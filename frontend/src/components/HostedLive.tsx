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
      <p className="local-setup-note" role={launchRequested ? "status" : undefined}>
        {launchRequested
          ? "وافق على فتح التطبيق عند طلب المتصفّح. إذا لم يظهر الطلب أو لم يبدأ التطبيق، شغّل مشغّل Windows المحدّث مرة واحدة."
          : "لربط زر البث بجهازك، افتح مشغّل Windows المحدّث مرة واحدة."}
      </p>
    </main>
  );
}
