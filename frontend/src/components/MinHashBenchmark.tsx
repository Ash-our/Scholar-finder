import { useState } from "react";
import benchmark from "../data/minhash-benchmark.json";

type Result = {
  records: number;
  method: string;
  generated: boolean;
  similarity_threshold: number;
  num_hash_tables?: number;
  seconds: number;
  observed_jvm_peak_delta_bytes: number;
  precision?: number | null;
  recall?: number | null;
  false_positive_rate?: number | null;
  false_negative_rate?: number | null;
  false_positives?: number;
  false_negatives?: number;
};

const results: Result[] = benchmark.results;
const sizes = [50, 100, 250, 500, 1000];
const tables = [4, 8, 16, 32];
const colors = ["#2563eb", "#0f766e", "#d97706", "#7c3aed", "#64748b"];

const methodName = (r: Result) =>
  r.method === "exhaustive_exact_jaccard"
    ? "Exact Jaccard"
    : `MinHash ${r.num_hash_tables} tables`;

type Metric = {
  title: string;
  unit: string;
  value: (r: Result) => number | null | undefined;
  approximateOnly?: boolean;
  maximum?: number;
};

function ChartPanel({
  metric,
  rows,
}: {
  metric: Metric;
  rows: Result[];
}) {
  const selected = rows.filter(
    r => !metric.approximateOnly || r.method === "spark_minhash_lsh"
  );

  const maximum = metric.maximum ?? Math.max(
    0.001,
    ...selected.map(r => metric.value(r) ?? 0)
  );

  const format = (v: number) =>
    Number(v.toFixed(3)).toLocaleString("en-US");

  return (
    <figure className="mh-chart" dir="ltr">
      <figcaption>{metric.title}</figcaption>
      <div className="mh-unit">{metric.unit}</div>

      <div className="mh-plot">
        <div className="mh-axis">
          {[1, 0.75, 0.5, 0.25, 0].map(v => (
            <span key={v}>{format(maximum * v)}</span>
          ))}
        </div>

        <div className="mh-groups">
          {sizes.map(size => (
            <div className="mh-group" key={size}>
              <div className="mh-bars">
                {selected.filter(r => r.records === size).map(r => {
                  const value = metric.value(r);
                  const index = r.num_hash_tables
                    ? tables.indexOf(r.num_hash_tables) + 1
                    : 0;

                  return (
                    <div
                      className="mh-bar-slot"
                      key={methodName(r)}
                      tabIndex={0}
                      aria-label={`${methodName(r)}: ${value == null ? "N/A" : format(value)}`}
                      title={`${size} records | ${methodName(r)} | ${value == null ? "N/A" : format(value) + " " + metric.unit}`}
                    >
                      {value == null ? (
                        <span className="mh-na">N/A</span>
                      ) : value === 0 ? (
                        <span className="mh-zero">0</span>
                      ) : (
                        <div
                          className="mh-bar"
                          style={{
                            height: `${Math.max(0, value / maximum * 100)}%`,
                            backgroundColor: colors[index],
                          }}
                        >
                          <span>{format(value)}</span>
                        </div>
                      )}
                    </div>
                  );
                })}
              </div>
              <small>{size}</small>
              <small>{size === 50 ? "Real" : "Generated"}</small>
            </div>
          ))}
        </div>
      </div>

      <div className="mh-legend">
        {!metric.approximateOnly && (
          <span><i style={{ background: colors[0] }} />Exact</span>
        )}
        {tables.map((n, i) => (
          <span key={n}>
            <i style={{ background: colors[i + 1] }} />{n} tables
          </span>
        ))}
      </div>
    </figure>
  );
}

export function MinHashBenchmark() {
  const [threshold, setThreshold] = useState(0.65);

  const rows = results.filter(
    r => r.similarity_threshold === threshold
  );

  const exact = (size: number) => rows.find(
    r => r.records === size && r.method === "exhaustive_exact_jaccard"
  );

  const percent = (value?: number | null) =>
    value == null ? null : value * 100;

  const metrics: Metric[] = [
    {
      title: "Execution Time",
      unit: "Seconds",
      value: r => r.seconds,
    },
    {
      title: "Observed JVM Memory Delta",
      unit: "MB",
      value: r => r.observed_jvm_peak_delta_bytes / 1000000,
    },
    {
      title: "Precision",
      unit: "%",
      maximum: 100,
      approximateOnly: true,
      value: r => percent(r.precision),
    },
    {
      title: "Recall",
      unit: "%",
      maximum: 100,
      approximateOnly: true,
      value: r => percent(r.recall),
    },
    {
      title: "False Positive Rate",
      unit: "%",
      maximum: 100,
      approximateOnly: true,
      value: r => percent(r.false_positive_rate),
    },
    {
      title: "False Negative Rate",
      unit: "%",
      maximum: 100,
      approximateOnly: true,
      value: r => percent(r.false_negative_rate),
    },
    {
      title: "Speedup vs Exact Jaccard",
      unit: "x",
      approximateOnly: true,
      value: r => {
        const baseline = exact(r.records);
        return baseline && r.seconds > 0
          ? baseline.seconds / r.seconds
          : null;
      },
    },
    {
      title: "False Negative Count",
      unit: "Pairs",
      maximum: Math.max(4, ...rows.map(r => r.false_negatives ?? 0)),
      approximateOnly: true,
      value: r => r.false_negatives,
    },
  ];

  const display = (v?: number | null, digits = 3) =>
    v == null ? "N/A" : v.toFixed(digits);

  return (
    <section className="minhash-benchmark">
      <div className="minhash-heading">
        <div>
          <h2>تقييم MinHash مقابل Jaccard الدقيق</h2>
          <p>تحليل الأداء والدقة واستهلاك الذاكرة باستخدام Apache Spark.</p>
        </div>
        <span className="benchmark-tag">Benchmark Results</span>
      </div>

      <div className="mh-stats">
        <div><strong>{benchmark.real_source_records}</strong><span>سجل حقيقي</span></div>
        <div><strong>1000</strong><span>أكبر حجم اختبار مولّد</span></div>
        <div><strong>{results.length}</strong><span>نتيجة اختبار</span></div>
        <div><strong>{benchmark.seed}</strong><span>Random Seed</span></div>
      </div>

      <div className="mh-controls">
        <strong>Similarity Threshold</strong>
        <div dir="ltr">
          {[0.65, 0.80].map(value => (
            <button
              key={value}
              type="button"
              aria-pressed={threshold === value}
              className={threshold === value ? "active" : ""}
              onClick={() => setThreshold(value)}
            >
              {value.toFixed(2)}
            </button>
          ))}
        </div>
      </div>

      <p className="mh-description">
        اختر عتبة التشابه لتحديث جميع الرسومات والجدول.
        البيانات الأكبر من 50 سجلًا مولّدة لأغراض الاختبار.
      </p>

      <div className="mh-chart-grid">
        {metrics.map(metric => (
          <ChartPanel key={metric.title} metric={metric} rows={rows} />
        ))}
      </div>

      <div className="minhash-notes">
        <h3>مقارنة عتبات التشابه</h3>
        <div className="mh-table-wrap" dir="ltr">
          <table className="mh-table">
            <thead>
              <tr>
                <th>Records</th>
                <th>Dataset</th>
                <th>Threshold</th>
                <th>Exact (s)</th>
                <th>MinHash 4 (s)</th>
                <th>Precision</th>
                <th>Recall</th>
              </tr>
            </thead>
            <tbody>
              {sizes.flatMap(size => [0.65, 0.80].map(t => {
                const baseline = results.find(r =>
                  r.records === size &&
                  r.similarity_threshold === t &&
                  r.method === "exhaustive_exact_jaccard"
                );
                const approximate = results.find(r =>
                  r.records === size &&
                  r.similarity_threshold === t &&
                  r.num_hash_tables === 4
                );
                return (
                  <tr key={`${size}-${t}`}>
                    <td>{size}</td>
                    <td>{size === 50 ? "Real" : "Generated"}</td>
                    <td>{t.toFixed(2)}</td>
                    <td>{display(baseline?.seconds)}</td>
                    <td>{display(approximate?.seconds)}</td>
                    <td>{display(percent(approximate?.precision), 1)}</td>
                    <td>{display(percent(approximate?.recall), 1)}</td>
                  </tr>
                );
              }))}
            </tbody>
          </table>
        </div>
      </div>

      <div className="minhash-notes">
        <h3>جدول النتائج التفصيلية</h3>
        <div className="mh-table-wrap" dir="ltr">
          <table className="mh-table">
            <thead>
              <tr>
                <th>Records</th>
                <th>Dataset</th>
                <th>Method</th>
                <th>Time (s)</th>
                <th>Memory (MB)</th>
                <th>Precision %</th>
                <th>Recall %</th>
                <th>FP</th>
                <th>FN</th>
              </tr>
            </thead>
            <tbody>
              {rows.map(r => (
                <tr key={`${r.records}-${methodName(r)}`}>
                  <td>{r.records}</td>
                  <td>{r.generated ? "Generated" : "Real"}</td>
                  <td>{methodName(r)}</td>
                  <td>{display(r.seconds)}</td>
                  <td>{display(r.observed_jvm_peak_delta_bytes / 1000000, 2)}</td>
                  <td>{display(percent(r.precision), 1)}</td>
                  <td>{display(percent(r.recall), 1)}</td>
                  <td>{r.false_positives ?? "N/A"}</td>
                  <td>{r.false_negatives ?? "N/A"}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </div>

      <div className="minhash-notes">
        <h3>منهجية التجربة وتفسير النتائج</h3>
        <p>تم استخدام 50 سجلًا حقيقيًا وأحجام مولّدة من 100 إلى 1000 سجل، مع 4 و8 و16 و32 جدول MinHash.</p>
        <p>القيمة N/A تعني أن المقياس غير معرّف أو غير قابل للتطبيق، ولا تعني صفرًا.</p>
        <p>القيمة الأكبر من 1 في Speedup تعني أن MinHash أسرع من Exact Jaccard، والأقل من 1 تعني العكس.</p>
        <p>وقت التنفيذ يشمل معالجة البيانات وجمع النتائج، لكنه يستثني بدء تشغيل Spark وتحميل المصدر.</p>
        <p>قياس الذاكرة يعتمد على عينات JVM كل 100ms، ولا يمثل كامل ذاكرة العملية أو الذاكرة المعزولة للخوارزمية.</p>
        <p>تفوق MinHash بأربعة جداول في بعض الأحجام الكبيرة عند عتبة 0.65، بينما كان Exact Jaccard أسرع في الأحجام الصغيرة. لا يمكن تعميم النتائج على جميع البيانات.</p>
        <p>هذه نتائج تجربة محفوظة وليست إحصائيات بث مباشر.</p>
      </div>
    </section>
  );
}
