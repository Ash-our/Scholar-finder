import { useEffect, useState } from "react";
import { Activity, ExternalLink } from "lucide-react";
import { isSavedCatalogue, request } from "../api";
import type { SourceResponse } from "../types";
import { formatDate, number } from "../labels";

export function SourceActivity() {
  const [data, setData] = useState<SourceResponse | null>(null);
  const [error, setError] = useState("");
  const savedAt = isSavedCatalogue ? data?.saved_at : undefined;
  const savedSchedule = savedAt ? data?.schedule : null;
  const summaryOnly = isSavedCatalogue && !savedAt;
  const streaming = summaryOnly ? null : data?.streaming;
  useEffect(() => {
    const controller = new AbortController();
    const load = () =>
      request<SourceResponse>("/sources", { signal: controller.signal })
        .then((next) => {
          if (!controller.signal.aborted) {
            setData(next);
            setError("");
          }
        })
        .catch((reason) => {
          if (!controller.signal.aborted) setError(reason.message);
        });
    void load();
    const interval = isSavedCatalogue ? undefined : setInterval(load, 10_000);
    return () => {
      controller.abort();
      clearInterval(interval);
    };
  }, []);
  return (
    <main className="secondary-page">
      <div className="page-heading">
        <h1>نشاط المصادر</h1>
        <p>
          {savedAt
            ? `نشاط محفوظ بتاريخ ${formatDate(savedAt, true)}. يعرض آخر حالة مسجّلة قبل الإيقاف.`
            : summaryOnly
              ? "مصادر الإعلانات المدرجة في الفهرس المحفوظ. تابع الجمع والمعالجة في النسخة المحلية."
              : "تعرّف على مصادر الإعلانات وآخر عمليات الجمع والمعالجة المسجلة."}
        </p>
      </div>
      {error && (
        <p className="error-copy" role="alert">
          {error}
        </p>
      )}
      {streaming && (
        <section className="stream-summary">
          <Activity size={25} />
          <div>
            <h2>المعالجة المتدفقة</h2>
            <p>
              {number(streaming.processed_events)} حدثًا محفوظًا ·{" "}
              {number(streaming.invalid_events)} سجلًا غير صالح
            </p>
          </div>
          <span>
            {streaming.windows.length
              ? "نوافذ معالجة مسجلة"
              : savedAt
                ? "لا توجد نوافذ مسجّلة"
                : "بانتظار أول نافذة معالجة"}
          </span>
        </section>
      )}
      {(!isSavedCatalogue || savedSchedule) && (
        <section className="collection-timing">
          <h2>
            {savedSchedule ? "جدول الجمع المحفوظ" : "متى يجمع التطبيق البيانات؟"}
          </h2>
          {savedSchedule ? (
            <p>
              فاصل الجمع أثناء التشغيل المحلي{" "}
              {number(savedSchedule.interval_seconds / 3600)} ساعات. يتوقف الجمع
              عند إيقاف النسخة المحلية.
            </p>
          ) : (
            <p>
              يبدأ الجمع مع تشغيل خدمات المشروع، ثم يتكرر كل{" "}
              {number((data?.schedule?.interval_seconds || 21600) / 3600)} ساعات.
              يحتاج بقاء الجهاز والخدمات شغّالة.
            </p>
          )}
          <div>
            <span>
              آخر بدء جمع:{" "}
              <strong>
                {formatDate(data?.schedule?.run_started_at, true)}
              </strong>
            </span>
            <span>
              {savedSchedule ? "آخر انتهاء للجمع" : "الجمع التالي المتوقع"}:{" "}
              <strong>
                {savedSchedule
                  ? formatDate(savedSchedule.last_finished_at, true)
                  : data?.schedule?.scheduler_connected
                    ? formatDate(data.schedule.next_run_at, true)
                    : "الجمع الدوري غير متصل حاليًا"}
              </strong>
            </span>
          </div>
        </section>
      )}
      <div className="source-table-wrap">
        <table className="source-table">
          <thead>
            <tr>
              <th>المصدر</th>
              {!summaryOnly && (
                <th>{savedAt ? "الحالة عند الحفظ" : "حالة الربط"}</th>
              )}
              <th>{summaryOnly ? "آخر رصد محفوظ" : "آخر جمع ناجح"}</th>
              <th>
                {summaryOnly
                  ? "الإعلانات المحفوظة"
                  : "الإعلانات في آخر جمع"}
              </th>
            </tr>
          </thead>
          <tbody>
            {data?.sources.map((source) => (
              <tr key={source.id}>
                <td>
                  <a href={source.url} target="_blank" rel="noreferrer">
                    {source.name}
                    <ExternalLink size={14} />
                  </a>
                  {source.note && <small>{source.note}</small>}
                </td>
                {!summaryOnly && (
                  <td>
                    <span
                      className={`source-state ${source.last_run?.status || "planned"}`}
                    >
                      {!source.adapter
                        ? "مرجع مخطط"
                        : !source.last_run
                          ? "لم يُشغّل بعد"
                          : source.last_run.status === "running"
                            ? "قيد الجمع (آخر حالة مسجلة)"
                            : source.last_run.status === "ok"
                              ? "تم الجمع"
                              : source.last_run.status === "partial"
                                ? "جمع جزئي"
                                : "تعذر الجمع"}
                    </span>
                    {!!source.last_run?.verification_deferred && (
                      <small>
                        التحقق الرسمي مؤجّل بسبب حدّ الطلبات (عدد الإعلانات{" "}
                        {number(source.last_run.verification_deferred)})
                      </small>
                    )}
                    {!isSavedCatalogue && source.last_run?.status === "error" && source.last_run.error && (
                      <small>{source.last_run.error}</small>
                    )}
                  </td>
                )}
                <td>
                  {formatDate(
                    summaryOnly
                      ? source.snapshot?.last_fetched_at
                      : source.last_run?.last_success_at,
                    true,
                  )}
                </td>
                <td>
                  {summaryOnly && source.snapshot
                    ? number(source.snapshot.count)
                    : source.last_run?.records !== undefined
                      ? number(source.last_run.records)
                      : "—"}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      </div>
      {streaming && streaming.windows.length > 0 && (
        <section className="window-panel">
          <h2>الأحداث حسب نوافذ زمنية</h2>
          <p className="muted">
            أعداد رسائل المصدر في نافذة 5 دقائق مع Watermark مدته 10 دقائق؛ لا
            تمثل عدد منح فريدة.
          </p>
          <div className="window-rows">
            {streaming.windows.slice(0, 12).map((window, index) => (
              <div key={`${window.source_id}-${window.window_start}-${index}`}>
                <strong>{window.source_id}</strong>
                <span>{formatDate(window.window_start, true)}</span>
                <span>
                  {window.event_type === "discovered"
                    ? "اكتشاف"
                    : window.event_type === "updated"
                      ? "تحديث"
                      : "إغلاق"}
                </span>
                <b>{number(window.count)}</b>
              </div>
            ))}
          </div>
        </section>
      )}
    </main>
  );
}
