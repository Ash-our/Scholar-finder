import { number, sourceNames } from "../labels";
import type { InsightsData } from "../types";

const reasons = {
  official_url: "الرابط الرسمي نفسه وعنوانان متشابهان",
  title_provider: "تشابه العنوان وتطابق الجهة المانحة",
  title_host_deadline: "تشابه العنوان وتطابق الموقع والموعد",
};
const deadlines = {
  same_day: "نفس يوم الإغلاق",
  different_days: "موعدان مختلفان",
  unknown: "الموعد غير مكتمل",
};

export function CrossSourceReview({
  review,
  onOpen,
}: {
  review?: InsightsData["cross_source_review"];
  onOpen: (id: string) => void;
}) {
  if (!review?.examples.length) return null;

  return (
    <section className="cross-review" aria-labelledby="cross-review-heading">
      <h2 id="cross-review-heading">إعلانات متشابهة من مصادر مختلفة</h2>
      <p>
        يشمل التحليل الفهرس الكامل قبل تطبيق الفلاتر. افتح الإعلانين لمقارنة
        شروط التقديم والمواعيد. لم يُدمج أي إعلان تلقائيًا.
      </p>
      <details>
        <summary>
          عرض {number(review.examples.length)} من {number(review.pairs)} زوجًا
          للمراجعة
        </summary>
        <ol>
          {review.examples.map((pair) => (
            <li key={JSON.stringify([pair.left_id, pair.right_id])}>
              <div className="cross-evidence">
                <strong>{reasons[pair.reason]}</strong>
                <span data-deadline={pair.deadline}>
                  {deadlines[pair.deadline]}
                </span>
                <span>
                  {pair.cycle === "same_year"
                    ? "نفس سنة التقديم"
                    : "سنة التقديم غير مؤكدة"}
                </span>
              </div>
              {(["left", "right"] as const).map((side) => {
                const source = pair[`${side}_source`];
                return (
                  <button key={side} onClick={() => onOpen(pair[`${side}_id`])}>
                    <bdi>{sourceNames[source] || source}</bdi>
                    <span dir="auto">{pair[`${side}_title`]}</span>
                  </button>
                );
              })}
            </li>
          ))}
        </ol>
      </details>
    </section>
  );
}
