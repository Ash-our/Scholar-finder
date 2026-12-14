import benchmark from "../data/minhash-catalogue.json";
import { formatDate, number } from "../labels";
import type { InsightsData } from "../types";

const { exact, minhash } = benchmark;
type Snapshot = Pick<
  InsightsData,
  | "engine"
  | "computed_at"
  | "lsh_parameters"
  | "catalogue_size"
  | "near_duplicate_pairs"
>;

export function MinHashBenchmark({ data }: { data: Snapshot }) {
  const saved = data.engine === "saved-catalogue";
  const settings = saved ? minhash : data.lsh_parameters;
  const records = saved ? data.catalogue_size : settings?.records;
  if (!settings || records == null) return null;

  const matchesBenchmark =
    records === minhash.records &&
    settings.num_hash_tables === minhash.num_hash_tables &&
    settings.similarity_threshold === minhash.similarity_threshold &&
    settings.seed === minhash.seed &&
    (!saved ||
      Date.parse(data.computed_at) === Date.parse(benchmark.snapshot_at));

  return (
    <section className="minhash-benchmark" aria-labelledby="minhash-title">
      <h2 id="minhash-title">تقييم MinHash مقابل Jaccard الدقيق</h2>
      <p>
        {saved ? "الفهرس المحفوظ بالكامل" : "آخر تحليل محلي في Spark"}
        {data.near_duplicate_pairs != null && (
          <> · أزواج مرشّحة للتشابه: {number(data.near_duplicate_pairs)}</>
        )}
      </p>
      <dl className="mh-stats">
        <div>
          <dt>حجم البيانات (سجل)</dt>
          <dd>{number(records)}</dd>
        </div>
        <div>
          <dt>جداول التجزئة</dt>
          <dd>{number(settings.num_hash_tables)}</dd>
        </div>
        <div>
          <dt>عتبة التشابه</dt>
          <dd>{settings.similarity_threshold}</dd>
        </div>
        <div>
          <dt>البذرة العشوائية</dt>
          <dd>{settings.seed}</dd>
        </div>
      </dl>
      {matchesBenchmark ? (
        <SavedComparison />
      ) : (
        <p>لا تتوفر مقارنة محفوظة لهذا الحجم وهذه الإعدادات.</p>
      )}
    </section>
  );
}

function percent(rate: number | null) {
  return rate == null ? "غير معرّف" : number(rate * 100) + "%";
}

function SavedComparison() {
  return (
    <>
      <h3>نتائج تجربة محفوظة على فهرس {formatDate(benchmark.snapshot_at)}</h3>
      <div className="mh-charts">
        <Comparison
          title="زمن التنفيذ"
          unit="s"
          baseline={exact.seconds}
          measured={minhash.seconds}
        />
        <Comparison
          title="الزيادة المرصودة في ذاكرة JVM"
          unit="MB"
          baseline={exact.observed_jvm_peak_delta_bytes / 1e6}
          measured={minhash.observed_jvm_peak_delta_bytes / 1e6}
        />
      </div>
      <dl className="mh-quality">
        <div>
          <dt>أزواج MinHash</dt>
          <dd>{number(minhash.pairs)}</dd>
        </div>
        <div>
          <dt>أزواج Jaccard</dt>
          <dd>{number(exact.pairs)}</dd>
        </div>
        <div>
          <dt>الدقة</dt>
          <dd dir="ltr">{percent(minhash.precision)}</dd>
        </div>
        <div>
          <dt>الاسترجاع</dt>
          <dd dir="ltr">{percent(minhash.recall)}</dd>
        </div>
        <div>
          <dt>أزواج خاطئة</dt>
          <dd>{number(minhash.false_positives)}</dd>
        </div>
        <div>
          <dt>أزواج فائتة</dt>
          <dd>{number(minhash.false_negatives)}</dd>
        </div>
      </dl>
      <p>
        الزمن يستثني بدء Spark وتحميل البيانات. تُقاس الذاكرة من الفرق بين
        البداية وأعلى قراءة كل 100 مللي ثانية.
      </p>
    </>
  );
}

function Comparison({
  title,
  unit,
  baseline,
  measured,
}: {
  title: string;
  unit: string;
  baseline: number;
  measured: number;
}) {
  const maximum = Math.max(baseline, measured);
  return (
    <figure>
      <figcaption>{title}</figcaption>
      {[measured, baseline].map((value, index) => (
        <div className="mh-bar" key={index}>
          <span dir="ltr">{index === 0 ? "MinHash" : "Exact Jaccard"}</span>
          <strong dir="ltr">
            {number(value)} {unit}
          </strong>
          <div aria-hidden="true">
            <div
              style={{ width: maximum ? `${(value / maximum) * 100}%` : 0 }}
            />
          </div>
        </div>
      ))}
    </figure>
  );
}
