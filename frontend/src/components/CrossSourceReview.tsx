import { useState } from "react";
import { isSavedCatalogue } from "../api";
import { DuplicateQueue } from "./DuplicateQueue";
import { PairEvidence } from "./PairEvidence";
import { number, sourceNames } from "../labels";
import type { InsightsData } from "../types";

export function CrossSourceReview({
  review,
  onOpen,
}: {
  review?: InsightsData["cross_source_review"];
  onOpen: (id: string) => void;
}) {
  const [active, setActive] = useState(false);
  const local =
    !isSavedCatalogue &&
    ["127.0.0.1", "localhost", "[::1]"].includes(window.location.hostname);
  if (!review?.examples.length) return null;

  return (
    <section className="cross-review" aria-labelledby="cross-review-heading">
      <h2 id="cross-review-heading">إعلانات متشابهة من مصادر مختلفة</h2>
      <p>
        يشمل التحليل الفهرس الكامل قبل تطبيق الفلاتر. افتح الإعلانين لمقارنة
        شروط التقديم والمواعيد. لم يُدمج أي إعلان تلقائيًا.
      </p>
      {local && (
        <button
          className="button primary review-toggle"
          type="button"
          aria-expanded={active}
          onClick={() => setActive(!active)}
        >
          {active ? "العودة إلى الأمثلة" : "بدء مراجعة التكرار"}
        </button>
      )}
      {active ? (
        <DuplicateQueue onOpen={onOpen} />
      ) : (
        <details>
          <summary>
            عرض {number(review.examples.length)} من {number(review.pairs)} زوجًا
            للمراجعة
          </summary>
          <ol>
            {review.examples.map((pair) => (
              <li key={JSON.stringify([pair.left_id, pair.right_id])}>
                <PairEvidence pair={pair} />
                {(["left", "right"] as const).map((side) => {
                  const source = pair[`${side}_source`];
                  return (
                    <button
                      key={side}
                      onClick={() => onOpen(pair[`${side}_id`])}
                    >
                      <bdi>{sourceNames[source] || source}</bdi>
                      <span dir="auto">{pair[`${side}_title`]}</span>
                    </button>
                  );
                })}
              </li>
            ))}
          </ol>
        </details>
      )}
    </section>
  );
}
