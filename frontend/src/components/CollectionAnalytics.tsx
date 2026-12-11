import { useEffect, useState } from "react";
import {
  ResponsiveContainer, LineChart, Line, BarChart, Bar,
  PieChart, Pie, Cell, XAxis, YAxis, CartesianGrid,
  Tooltip, Legend
} from "recharts";
import { request, isSavedCatalogue } from "../api";
import type { CatalogueResponse, Scholarship } from "../types";

const palette = [
  "#2563eb", "#16a34a", "#0891b2", "#d97706",
  "#9333ea", "#dc2626", "#64748b", "#db2777"
];

export function CollectionAnalytics() {
  const [records, setRecords] = useState<Scholarship[]>([]);
  const [mode, setMode] = useState<"time" | "total">("time");
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState("");
  const [refresh, setRefresh] = useState(0);

  useEffect(() => {
    const controller = new AbortController();

    async function load() {
      setLoading(true);
      setError("");

      try {
        const all = new Map<string, Scholarship>();
        let offset = 0;
        let expectedTotal: number | undefined;

        while (!controller.signal.aborted) {
          const page = await request<CatalogueResponse>(
            `/scholarships?status=all&sort=title&limit=100&offset=${offset}`,
            { signal: controller.signal }
          );

          expectedTotal ??= page.total;

          if (page.total !== expectedTotal) {
            throw new Error("تغير الفهرس أثناء التحميل. أعد المحاولة.");
          }

          for (const item of page.items) {
            all.set(item.id, item);
          }

          offset += page.items.length;

          if (offset >= expectedTotal) break;

          if (!page.items.length) {
            throw new Error("لم يكتمل تحميل الفهرس.");
          }
        }

        if (!controller.signal.aborted) {
          if (all.size !== expectedTotal) {
            throw new Error("تغيرت السجلات أثناء التحميل. أعد المحاولة.");
          }

          setRecords([...all.values()]);
        }
      } catch (reason) {
        if (!controller.signal.aborted) {
          setError(reason instanceof Error
            ? reason.message
            : "تعذر تحميل البيانات");
        }
      } finally {
        if (!controller.signal.aborted) setLoading(false);
      }
    }

    void load();
    return () => controller.abort();
  }, [refresh]);

  const sourceCounts = new Map<string, number>();
  const dailyCounts = new Map<string, Map<string, number>>();
  let latest = 0;
  let missingDates = 0;

  const timestamps = records
    .map(record => Date.parse(record.fetched_at))
    .filter(Number.isFinite)
    .map(time => new Date(time).toISOString());

  const distinctDays = new Set(timestamps.map(t => t.slice(0, 10)));
  const distinctHours = new Set(timestamps.map(t => t.slice(0, 13)));

  const granularity =
    distinctDays.size > 1 ? "day" :
    distinctHours.size > 1 ? "hour" : "minute";

  for (const record of records) {
    const source = record.source_id || "Unknown";

    sourceCounts.set(source, (sourceCounts.get(source) ?? 0) + 1);

    const time = Date.parse(record.fetched_at);

    if (!Number.isFinite(time)) {
      missingDates++;
      continue;
    }

    latest = Math.max(latest, time);
    const iso = new Date(time).toISOString();

    const day = granularity === "day"
      ? iso.slice(0, 10)
      : granularity === "hour"
        ? iso.slice(0, 13).replace("T", " ") + ":00"
        : iso.slice(0, 16).replace("T", " ");

    if (!dailyCounts.has(day)) {
      dailyCounts.set(day, new Map());
    }

    const counts = dailyCounts.get(day)!;
    counts.set(source, (counts.get(source) ?? 0) + 1);
  }

  const totals = [...sourceCounts.entries()]
    .map(([name, value]) => ({ name, value }))
    .sort((a, b) => b.value - a.value);

  const sources = totals.map(row => row.name);

  const timeline = [...dailyCounts.entries()]
    .sort(([a], [b]) => a.localeCompare(b))
    .map(([date, counts]) => ({
      date,
      total: [...counts.values()].reduce((a, b) => a + b, 0),
      ...Object.fromEntries(
        sources.map((source, index) => [
          `source${index}`, counts.get(source) ?? 0
        ])
      )
    }));

  return (
    <section className="collection-analytics">
      <div className="collection-heading">
        <div>
          <h2>نشاط جمع المنح الدراسية</h2>
          <p>توزيع إعلانات الفهرس حسب المصدر ووقت الجلب المسجل</p>
        </div>

        <button
          type="button"
          className="collection-refresh"
          onClick={() => setRefresh(value => value + 1)}
          disabled={loading}
        >
          تحديث البيانات
        </button>
      </div>

      <div className="collection-toggle">
        <button
          type="button"
          aria-pressed={mode === "time"}
          onClick={() => setMode("time")}
        >
          مع الوقت
        </button>
        <button
          type="button"
          aria-pressed={mode === "total"}
          onClick={() => setMode("total")}
        >
          الإجماليات
        </button>
      </div>

      {loading ? (
        <p>جارٍ تحميل بيانات الجمع...</p>
      ) : error ? (
        <p role="alert">{error}</p>
      ) : !records.length ? (
        <p>لا تتوفر بيانات جمع حاليًا.</p>
      ) : (
        <>
          <div className="collection-stats">
            <div>
              <strong>{records.length.toLocaleString()}</strong>
              <span>إجمالي الإعلانات</span>
            </div>
            <div>
              <strong>{sources.length}</strong>
              <span>عدد المصادر</span>
            </div>
            <div>
              <strong>{latest ? new Date(latest).toLocaleString("en-GB") : "N/A"}</strong>
              <span>آخر وقت جلب مسجل</span>
            </div>
          </div>

          {mode === "time" ? (
            <div className="collection-chart" dir="ltr">
              <h3>Listings by Fetch Time (UTC)</h3>
              <p className="collection-note">
                Grouped by {granularity}
              </p>
              {timeline.length === 1 && (
                <p className="collection-note">
                  All valid timestamps fall within one time interval.
                </p>
              )}
              {!timeline.length ? (
                <p>No valid fetch timestamps.</p>
              ) : (
                <ResponsiveContainer width="100%" height={360}>
                  <LineChart data={timeline}>
                    <CartesianGrid strokeDasharray="3 3" opacity={0.3} />
                    <XAxis dataKey="date" tick={{ fontSize: 11 }} />
                    <YAxis allowDecimals={false} width={45} />
                    <Tooltip />
                    <Legend />
                    <Line
                      type="linear"
                      dataKey="total"
                      name="Total"
                      stroke="#334155"
                      strokeDasharray="5 3"
                      strokeWidth={3}
                      dot={{ r: 4 }}
                    />
                    {sources.map((source, index) => (
                      <Line
                        key={source}
                        type="linear"
                        dataKey={`source${index}`}
                        name={source}
                        stroke={palette[index % palette.length]}
                        strokeWidth={2}
                        dot={{ r: 4 }}
                        activeDot={{ r: 7 }}
                        isAnimationActive={false}
                      />
                    ))}
                  </LineChart>
                </ResponsiveContainer>
              )}
            </div>
          ) : (
            <div className="collection-grid" dir="ltr">
              <div className="collection-chart">
                <h3>Listings by Source</h3>
                <ResponsiveContainer width="100%" height={340}>
                  <PieChart>
                    <Pie
                      data={totals}
                      dataKey="value"
                      nameKey="name"
                      innerRadius="48%"
                      outerRadius="78%"
                      isAnimationActive={false}
                    >
                      {totals.map((row, index) => (
                        <Cell
                          key={row.name}
                          fill={palette[index % palette.length]}
                        />
                      ))}
                    </Pie>
                    <Tooltip />
                    <Legend />
                  </PieChart>
                </ResponsiveContainer>
              </div>

              <div className="collection-chart">
                <h3>Source Totals</h3>
                <ResponsiveContainer
                  width="100%"
                  height={Math.max(340, totals.length * 42)}
                >
                  <BarChart data={totals} layout="vertical">
                    <CartesianGrid strokeDasharray="3 3" opacity={0.3} />
                    <XAxis type="number" allowDecimals={false} />
                    <YAxis
                      type="category"
                      dataKey="name"
                      width={100}
                      tick={{ fontSize: 11 }}
                    />
                    <Tooltip />
                    <Bar dataKey="value" name="Listings" radius={[0, 5, 5, 0]}>
                      {totals.map((row, index) => (
                        <Cell
                          key={row.name}
                          fill={palette[index % palette.length]}
                        />
                      ))}
                    </Bar>
                  </BarChart>
                </ResponsiveContainer>
              </div>
            </div>
          )}

          <div className="collection-source-list">
            {totals.map((row, index) => (
              <div key={row.name}>
                <span>
                  <i style={{ background: palette[index % palette.length] }} />
                  {row.name}
                </span>
                <strong>{row.value.toLocaleString()}</strong>
              </div>
            ))}
          </div>

          <p className="collection-note">
            {isSavedCatalogue
              ? "البيانات من الفهرس المحفوظ."
              : "البيانات من الفهرس الحالي عبر API."}
            {" "}يشمل التحليل جميع الإعلانات بغض النظر عن الفلاتر.
            يعرض الرسم تاريخ الجلب المسجل لكل إعلان، وليس سجل جميع
            أحداث الجمع التاريخية.
            {missingDates > 0 && ` عدد السجلات دون تاريخ صالح: ${missingDates}.`}
          </p>
        </>
      )}
    </section>
  );
}
