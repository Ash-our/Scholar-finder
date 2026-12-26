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

type Example = NonNullable<
  InsightsData["cross_source_review"]
>["examples"][number];
export function PairEvidence({
  pair,
}: {
  pair: Pick<Example, "reason" | "cycle" | "deadline">;
}) {
  return (
    <div className="cross-evidence">
      <strong>{reasons[pair.reason]}</strong>
      <span data-deadline={pair.deadline}>{deadlines[pair.deadline]}</span>
      <span>
        {pair.cycle === "same_year"
          ? "نفس سنة التقديم"
          : "سنة التقديم غير مؤكدة"}
      </span>
    </div>
  );
}
