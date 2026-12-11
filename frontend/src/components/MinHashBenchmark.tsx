import { useState } from "react";
import {
  ResponsiveContainer, LineChart, Line, BarChart, Bar,
  PieChart, Pie, Cell, XAxis, YAxis, CartesianGrid,
  Tooltip, Legend, ReferenceLine
} from "recharts";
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

const formatValue = (value: number) =>
  Number(value.toFixed(3)).toLocaleString("en-US");

function ChartPanel({
  metric,
  rows,
  selectedSize,
  selectedTables,
}: {
  metric: Metric;
  rows: Result[];
  selectedSize: number;
  selectedTables: number;
}) {
  const isDonut = metric.unit === "%";
  const isLine =
    metric.title === "Execution Time" ||
    metric.title === "Speedup vs Exact Jaccard";

  const series = [
    ...(!metric.approximateOnly
      ? [{ key: "exact", name: "Exact Jaccard", color: colors[0] }]
      : []),
    ...tables.map((n, i) => ({
      key: `mh${n}`,
      name: `MinHash ${n}`,
      color: colors[i + 1],
    })),
  ];

  const chartData = sizes.map(size => {
    const point: Record<string, number | string | null> = {
      records: size,
      dataset: size === 50 ? "Real" : "Generated",
    };

    for (const r of rows.filter(r => r.records === size)) {
      const key = r.num_hash_tables
        ? `mh${r.num_hash_tables}`
        : "exact";
      point[key] = metric.value(r) ?? null;
    }

    return point;
  });

  const selected = rows.find(r =>
    r.records === selectedSize &&
    r.num_hash_tables === selectedTables
  );

  const value = selected ? metric.value(selected) : null;
  const isError = metric.title.includes("False");
  const mainColor = isError ? "#dc2626" : "#0f766e";

  const donutData = value == null ? [] : [
    { name: metric.title, value },
    { name: isError ? "Non-error rate" : "Remaining", value: 100 - value },
  ];

  const tooltipFormatter = (v: unknown) =>
    typeof v === "number"
      ? `${formatValue(v)} ${metric.unit}`
      : "N/A";

  return (
    <figure className="mh-chart mh-modern-chart" dir="ltr">
      <figcaption>{metric.title}</figcaption>
      <div className="mh-unit">{metric.unit}</div>

      {isDonut ? (
        <>
          <div className="mh-donut-wrap">
            {value == null ? (
              <div className="mh-donut-na">N/A</div>
            ) : (
              <ResponsiveContainer width="100%" height={240}>
                <PieChart>
                  <Pie
                    data={donutData}
                    dataKey="value"
                    nameKey="name"
                    innerRadius="62%"
                    outerRadius="85%"
                    stroke="none"
                    isAnimationActive={false}
                  >
                    <Cell fill={mainColor} />
                    <Cell fill={isError ? "#16a34a" : "#e2e8f0"} />
                  </Pie>
                  <Tooltip formatter={tooltipFormatter} />
                </PieChart>
              </ResponsiveContainer>
            )}
            <div className="mh-donut-center">
              <strong>
                {value == null ? "N/A" : `${formatValue(value)}%`}
              </strong>
              <small>{metric.title}</small>
            </div>
          </div>

          <div className="mh-selection-summary">
            <span>{selectedSize} records</span>
            <span>{selectedSize === 50 ? "Real" : "Generated"}</span>
            <span>{selectedTables} hash tables</span>
          </div>
        </>
      ) : isLine ? (
        <ResponsiveContainer width="100%" height={310}>
          <LineChart data={chartData} margin={{ top: 12, right: 18, left: 0, bottom: 12 }}>
            <CartesianGrid strokeDasharray="3 3" opacity={0.25} />
            <XAxis dataKey="records" tick={{ fontSize: 11 }} />
            <YAxis tick={{ fontSize: 11 }} width={48} domain={[0, "auto"]} />
            <Tooltip
              formatter={tooltipFormatter}
              labelFormatter={label =>
                `${label} records (${Number(label) === 50 ? "Real" : "Generated"})`
              }
            />
            <Legend wrapperStyle={{ fontSize: 11 }} />
            {metric.title.includes("Speedup") && (
              <ReferenceLine y={1} stroke="#64748b" strokeDasharray="5 5" />
            )}
            {series.map(item => (
              <Line
                key={item.key}
                type="linear"
                dataKey={item.key}
                name={item.name}
                stroke={item.color}
                strokeWidth={2.5}
                dot={{ r: 4 }}
                activeDot={{ r: 7 }}
                connectNulls={false}
                isAnimationActive={false}
              />
            ))}
          </LineChart>
        </ResponsiveContainer>
      ) : (
        <ResponsiveContainer width="100%" height={350}>
          <BarChart
            layout="vertical"
            data={chartData}
            margin={{ top: 8, right: 18, left: 0, bottom: 8 }}
          >
            <CartesianGrid strokeDasharray="3 3" opacity={0.25} />
            <XAxis
              type="number"
              domain={[0, metric.maximum ?? "auto"]}
              tick={{ fontSize: 11 }}
            />
            <YAxis
              type="category"
              dataKey="records"
              width={48}
              tick={{ fontSize: 11 }}
            />
            <Tooltip formatter={tooltipFormatter} />
            <Legend wrapperStyle={{ fontSize: 11 }} />
            {series.map(item => (
              <Bar
                key={item.key}
                dataKey={item.key}
                name={item.name}
                fill={item.color}
                radius={[0, 4, 4, 0]}
                isAnimationActive={false}
              />
            ))}
          </BarChart>
        </ResponsiveContainer>
      )}

      {!isDonut && (
        <div className="mh-chart-footer">
          Dataset size: 50 real records; 100-1000 generated.
        </div>
      )}

      {metric.title === "False Negative Count" &&
        rows.every(r => (r.false_negatives ?? 0) === 0) && (
          <div className="mh-zero-summary">
            0 false negatives across all tested configurations
          </div>
        )}
    </figure>
  );
}

export function MinHashBenchmark() {
  const [threshold, setThreshold] = useState(0.65);
  const [selectedSize, setSelectedSize] = useState(50);
  const [selectedTables, setSelectedTables] = useState(4);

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

      <div className="mh-filter-panel" dir="ltr">
        <label>
          Dataset size
          <select
            value={selectedSize}
            onChange={e => setSelectedSize(Number(e.target.value))}
          >
            {sizes.map(size => (
              <option key={size} value={size}>
                {size} records ({size === 50 ? "Real" : "Generated"})
              </option>
            ))}
          </select>
        </label>
        <label>
          Hash tables
          <select
            value={selectedTables}
            onChange={e => setSelectedTables(Number(e.target.value))}
          >
            {tables.map(n => (
              <option key={n} value={n}>{n} tables</option>
            ))}
          </select>
        </label>
        <small>Filters apply to percentage charts.</small>
      </div>

      <div className="mh-chart-grid">
        {metrics.map(metric => (
          <ChartPanel
            key={metric.title}
            metric={metric}
            rows={rows}
            selectedSize={selectedSize}
            selectedTables={selectedTables}
          />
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
