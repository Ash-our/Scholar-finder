import { useEffect, useId, useState } from "react";
import {
  ArrowLeft,
  ArrowRight,
  ArrowUpToLine,
  ChevronDown,
  RefreshCw,
} from "lucide-react";
import { request } from "../api";
import type { ActivityResponse, StreamEvent } from "../types";
import { formatDate, number } from "../labels";

const sourceNames: Record<string, string> = {
  finder: "مبادرة منح غزة",
  iefa: "IEFA",
  scholarpal: "ScholarPal",
  official: "جهة رسمية",
  scholars4dev: "Scholars4dev",
  amideast: "Amideast",
  hohenheim: "جامعة هوهنهايم",
  euroculture: "Euroculture",
  bilkent: "جامعة بيلكنت",
  bristol: "جامعة بريستول",
  "cambridge-trust": "Cambridge Trust",
  goldsmiths: "جامعة غولدسميث",
  ucl: "University College London",
  american: "American University",
  twente: "جامعة توينتي",
};
const eventNames: Record<StreamEvent["event_type"], string> = {
  discovered: "إضافة",
  updated: "تحديث",
  closed: "إغلاق",
};
const eventClock = new Intl.DateTimeFormat("ar-PS-u-nu-latn", {
  timeStyle: "medium",
});

function EventTime({ label, value }: { label: string; value: string }) {
  const date = new Date(value);
  return (
    <td className="live-event-time">
      <span className="live-time-label" aria-hidden="true">
        {label}
      </span>
      <time dateTime={value}>
        {formatDate(value)}{" "}
        {value && Number.isFinite(date.getTime()) && (
          <span>في {eventClock.format(date)}</span>
        )}
      </time>
    </td>
  );
}

function ProcessingDetails({
  transport,
}: {
  transport: NonNullable<StreamEvent["transport"]>;
}) {
  const [open, setOpen] = useState(false);
  const id = useId();
  return (
    <div className="live-event-details">
      <button
        type="button"
        aria-expanded={open}
        aria-controls={id}
        onClick={() => setOpen((current) => !current)}
      >
        تفاصيل المعالجة
        <ChevronDown size={15} aria-hidden="true" />
      </button>
      <div className="live-event-panel" id={id} aria-hidden={!open}>
        <div>
          <dl lang="en" dir="ltr">
            <div>
              <dt>Kafka topic</dt>
              <dd>{transport.topic}</dd>
            </div>
            <div>
              <dt>Partition</dt>
              <dd>{transport.partition}</dd>
            </div>
            <div>
              <dt>Offset</dt>
              <dd>{transport.offset}</dd>
            </div>
          </dl>
        </div>
      </div>
    </div>
  );
}

function EventRow({
  event,
  onOpen,
}: {
  event: StreamEvent;
  onOpen: (id: string) => void;
}) {
  return (
    <tr data-event-id={event.event_id}>
      <th scope="row">
        <button
          type="button"
          onClick={() => onOpen(event.scholarship_id)}
          className="live-event-title"
          dir="auto"
        >
          {event.title}
        </button>
        <div className="live-event-source">
          <bdi>{sourceNames[event.source_id] || event.source_id}</bdi>
          {event.mode === "replay" && <span>إعادة بث</span>}
          {event.applied === false && <span>نسخة أقدم</span>}
        </div>
        {event.transport && <ProcessingDetails transport={event.transport} />}
      </th>
      <td className="live-event-type">
        <span className={"live-event-kind " + event.event_type}>
          {eventNames[event.event_type]}
        </span>
      </td>
      <EventTime label="رُصد" value={event.observed_at} />
      <EventTime label="حُفظ" value={event.processed_at} />
    </tr>
  );
}

export function LiveActivity({ onOpen }: { onOpen: (id: string) => void }) {
  const [history, setHistory] = useState<string[]>([]);
  const cursor = history.at(-1);
  const [refresh, setRefresh] = useState(0);
  const [loaded, setLoaded] = useState<{
    cursor?: string;
    data: ActivityResponse;
  }>();
  const [failed, setFailed] = useState<{ cursor?: string; message: string }>();

  useEffect(() => {
    const controller = new AbortController();
    const query = new URLSearchParams({ limit: "20" });
    if (cursor) query.set("cursor", cursor);
    let timer: number | undefined;

    async function load() {
      try {
        const data = await request<ActivityResponse>(
          "/stream/activity?" + query,
          {
            signal: controller.signal,
            cache: "no-store",
          },
        );
        if (!controller.signal.aborted) {
          setLoaded({ cursor, data });
          setFailed(undefined);
        }
      } catch {
        if (!controller.signal.aborted)
          setFailed({ cursor, message: "تعذّر تحميل الأحداث. حاول التحديث." });
      } finally {
        if (!cursor && !controller.signal.aborted)
          timer = window.setTimeout(load, 3000);
      }
    }

    void load();
    return () => {
      controller.abort();
      window.clearTimeout(timer);
    };
  }, [cursor, refresh]);

  const data = loaded?.cursor === cursor ? loaded?.data : undefined;
  const metrics = loaded?.data;
  const error = failed?.cursor === cursor ? failed?.message : undefined;
  const nextCursor = data?.next_cursor;
  const streaming = metrics?.streaming;
  const schedule = metrics?.schedule;
  const collectorStatus = schedule?.scheduler_connected
    ? schedule.status === "running"
      ? "يجري الآن"
      : formatDate(schedule.next_run_at, true)
    : "—";

  function goToLatest() {
    if (history.length) setHistory([]);
    else setRefresh((value) => value + 1);
  }

  return (
    <main className="secondary-page live-page live-dashboard">
      <div className="live-dashboard-heading">
        <h1>البث المباشر للمنح</h1>
        <button className="button outline" type="button" onClick={goToLatest}>
          {history.length ? (
            <ArrowUpToLine size={17} />
          ) : (
            <RefreshCw size={16} />
          )}
          {history.length ? "أحدث الأحداث" : "تحديث"}
        </button>
      </div>

      <dl className="live-overview">
        <div>
          <dt>معالج البث</dt>
          <dd
            className="live-processor"
            data-online={streaming?.processor_connected === true}
          >
            {streaming
              ? streaming.processor_connected
                ? "متصل"
                : "غير متصل"
              : "—"}
          </dd>
        </div>
        <div>
          <dt>الأحداث المحفوظة</dt>
          <dd data-testid="stream-event-count">
            {streaming ? number(streaming.processed_events) : "—"}
          </dd>
        </div>
        <div>
          <dt>
            {schedule?.scheduler_connected && schedule.status === "running"
              ? "جمع المصادر"
              : "الجمع التالي"}
          </dt>
          <dd>{collectorStatus}</dd>
        </div>
      </dl>

      <section
        className="live-feed"
        aria-labelledby="live-feed-heading"
        aria-busy={!data && !error}
      >
        <div className="live-feed-heading">
          <div>
            <h2 id="live-feed-heading">سجل البث</h2>
            {data && !cursor && (
              <span className="live-feed-auto">تحديث تلقائي</span>
            )}
          </div>
          {(nextCursor || history.length > 0) && (
            <nav className="live-pagination" aria-label="صفحات سجل البث">
              <button
                className="button outline compact"
                type="button"
                disabled={history.length === 0}
                onClick={() => setHistory((previous) => previous.slice(0, -1))}
              >
                <ArrowRight size={16} /> السابق
              </button>
              <span aria-live="polite">صفحة {number(history.length + 1)}</span>
              <button
                className="button outline compact"
                type="button"
                disabled={!nextCursor}
                onClick={() => {
                  if (nextCursor)
                    setHistory((previous) =>
                      previous.at(-1) === cursor
                        ? [...previous, nextCursor]
                        : previous,
                    );
                }}
              >
                التالي <ArrowLeft size={16} />
              </button>
            </nav>
          )}
        </div>
        {error && (
          <p className="live-feed-message error-copy" role="alert">
            {error}
          </p>
        )}
        {!data && !error && (
          <p className="live-feed-message" role="status">
            جارٍ تحميل الأحداث…
          </p>
        )}
        {data && !data.events.length && (
          <p className="live-feed-message">لا توجد أحداث بث مسجلة بعد.</p>
        )}
        {data && data.events.length > 0 && (
          <table
            className="live-event-table"
            aria-labelledby="live-feed-heading"
          >
            <thead>
              <tr>
                <th scope="col">المنحة</th>
                <th scope="col">الحدث</th>
                <th scope="col">رُصد</th>
                <th scope="col">حُفظ</th>
              </tr>
            </thead>
            <tbody>
              {data.events.map((event) => (
                <EventRow key={event.event_id} event={event} onOpen={onOpen} />
              ))}
            </tbody>
          </table>
        )}
      </section>
    </main>
  );
}
