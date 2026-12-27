import { CheckCircle2, Files } from "lucide-react";
import { formatDate, sourceNames, statusLabels } from "../labels";
import type { Scholarship } from "../types";
import "./listing-sources.css";

function nameOf(row: Scholarship) {
  return sourceNames[row.source_id] ?? row.source_id;
}

// A reviewed multi-line deadline gives the short scope first, then instructions.
// Keep single-line source text intact for the evidence panel.
export function deadlineGuidance(row: Scholarship) {
  const [scope, ...lines] = (row.deadline_text ?? "").split("\n");
  const instructions = lines.join("\n").trim();
  return scope.trim() && instructions
    ? { scope: scope.trim(), instructions }
    : null;
}

export function deadlineOf(row: Scholarship) {
  if (!row.deadline)
    return row.open_evidence === "rolling" ? "تقديم مستمر" : "الموعد غير محدد";
  // Keep the calendar day published by the source, even across time zones.
  const scope = deadlineGuidance(row)?.scope;
  return [
    formatDate(row.deadline.slice(0, 10)),
    scope,
    row.deadline_confidence === "estimated" && "تقديري",
    row.deadline_confidence === "unknown" && "بحاجة تحقق",
  ]
    .filter(Boolean)
    .join(" · ");
}

export function SourceSummary({ listings }: { listings: Scholarship[] }) {
  return (
    <div className="source-summary">
      <strong>
        <Files size={15} aria-hidden /> المصادر والمواعيد
      </strong>
      {listings.map((row) => (
        <span key={row.id}>
          <bdi>{nameOf(row)}</bdi>
          <bdi>{deadlineOf(row)}</bdi>
        </span>
      ))}
    </div>
  );
}

export function SourceChooser({
  listings,
  selected,
  onSelect,
}: {
  listings: Scholarship[];
  selected: string;
  onSelect: (id: string) => void;
}) {
  return (
    <fieldset className="source-chooser">
      <legend>اختر المصدر لعرض تفاصيل الإعلان</legend>
      <div>
        {listings.map((row) => (
          <button
            key={row.id}
            type="button"
            aria-pressed={row.id === selected}
            onClick={() => onSelect(row.id)}
          >
            <strong>
              <bdi>{nameOf(row)}</bdi>
              {row.id === selected && <CheckCircle2 size={16} aria-hidden />}
            </strong>
            <span>
              <bdi>{deadlineOf(row)}</bdi> ·{" "}
              {statusLabels[row.application_state]}
            </span>
          </button>
        ))}
      </div>
    </fieldset>
  );
}

const confidence = {
  confirmed: "موعد مؤكّد",
  estimated: "موعد تقديري",
  recurring: "موعد متكرّر",
  unknown: "الموعد بحاجة تحقّق",
};
const evidence = {
  accepting_applications: "الجهة تعلن استقبال الطلبات",
  date_window: "فترة تقديم محددة",
  rolling: "تقديم مستمر أو ترشيح تلقائي",
};

export function SourceEvidence({ record }: { record: Scholarship }) {
  return (
    <section
      className="detail-section source-evidence"
      aria-label="أدلة التحقق"
    >
      <h4>
        الموعد والتحقّق من <bdi>{nameOf(record)}</bdi>
      </h4>
      {record.title_ar && record.title_ar !== record.title && (
        <p dir="auto">{record.title}</p>
      )}
      {record.deadline_text && <p dir="auto">{record.deadline_text}</p>}
      <div className="evidence-meta">
        <span>{confidence[record.deadline_confidence]}</span>
        {record.deadline && record.deadline.length > 10 && (
          <bdi>{record.deadline}</bdi>
        )}
        {record.deadline_timezone && <bdi>{record.deadline_timezone}</bdi>}
        {record.open_evidence && <span>{evidence[record.open_evidence]}</span>}
      </div>
      <dl>
        <div>
          <dt>آخر فحص للمصدر</dt>
          <dd>{formatDate(record.source_checked_at, true)}</dd>
        </div>
        <div>
          <dt>آخر تحقّق من الجهة الرسمية</dt>
          <dd>{formatDate(record.official_verified_at, true)}</dd>
        </div>
      </dl>
      {record.verification_note && <p dir="auto">{record.verification_note}</p>}
    </section>
  );
}
