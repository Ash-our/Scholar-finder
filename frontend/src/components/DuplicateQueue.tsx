import { useEffect, useRef, useState } from "react";
import { ExternalLink, RefreshCw } from "lucide-react";
import { request } from "../api";
import { degreeLabels, formatDate, number, sourceNames } from "../labels";
import type { InsightsData, Scholarship } from "../types";
import { PairEvidence } from "./PairEvidence";
import "./duplicate-queue.css";

const filters = {
  priority: "الأولوية",
  pending: "كلّ ما ينتظر القرار",
  deferred: "مؤجّل",
  approved: "تكرار مؤكّد",
  distinct: "إعلانان منفصلان",
};
const actions = {
  approved: "تأكيد التكرار",
  distinct: "إبقاء الإعلانين منفصلين",
  deferred: "تأجيل القرار",
  pending: "إعادة فتح المراجعة",
};

type Filter = keyof typeof filters;
type Status = keyof typeof actions;
type Listing = Pick<
  Scholarship,
  | "id"
  | "title"
  | "provider"
  | "cycle"
  | "deadline"
  | "deadline_text"
  | "degrees"
  | "official_url"
  | "source_id"
>;
type Item = Pick<
  NonNullable<InsightsData["cross_source_review"]>["examples"][number],
  "reason" | "cycle" | "deadline"
> & {
  review_id: string;
  version: number;
  left: Listing;
  right: Listing;
  status: Status;
  question: string | null;
  history: { status: Status; note: string; decided_at: string }[];
};
type Decision = Pick<Item, "review_id" | "version" | "status"> & {
  note: string;
};

function reviews(input: Decision | { action: "list" }, signal?: AbortSignal) {
  return request<{ items: Item[] }>("/local/duplicate-reviews", {
    method: "POST",
    headers: {
      "Content-Type": "application/json",
      "X-ScholarFinder-Action": "review",
    },
    body: JSON.stringify(input),
    signal,
  });
}

function matches(item: Item, filter: Filter) {
  return filter === "priority"
    ? item.status === "pending" && !!item.question
    : item.status === filter;
}

type Open = (id: string) => void;

export function DuplicateQueue({ onOpen }: { onOpen: Open }) {
  const [items, setItems] = useState<Item[]>([]);
  const [filter, setFilter] = useState<Filter>("priority");
  const [selected, setSelected] = useState("");
  const [busy, setBusy] = useState(true);
  const [error, setError] = useState("");
  const [notice, setNotice] = useState("");
  const [reload, setReload] = useState(0);
  const result = useRef<HTMLParagraphElement>(null);

  useEffect(() => {
    result.current?.focus();
  }, [notice, error]);

  useEffect(() => {
    const controller = new AbortController();
    setBusy(true);
    setNotice("");
    setError("");
    reviews({ action: "list" }, controller.signal)
      .then(({ items }) => {
        if (controller.signal.aborted) return;
        setItems(items);
        if (reload === 0 && !items.some((item) => matches(item, "priority")))
          setFilter("pending");
      })
      .catch((reason) => {
        if (!controller.signal.aborted) setError(reason.message);
      })
      .finally(() => {
        if (!controller.signal.aborted) setBusy(false);
      });
    return () => controller.abort();
  }, [reload]);

  async function save(input: Decision) {
    setBusy(true);
    setError("");
    setNotice("");
    try {
      const next = await reviews(input);
      setItems(next.items);
      setSelected("");
      setNotice(
        "حُفظ القرار ضمن «" + filters[input.status] + "». لم يتغيّر أي إعلان.",
      );
    } catch (reason) {
      setError(reason instanceof Error ? reason.message : "تعذّر حفظ القرار");
    } finally {
      setBusy(false);
    }
  }

  const visible = items.filter((item) => matches(item, filter));
  const item =
    visible.find((item) => item.review_id === selected) ?? visible[0];
  return (
    <div className="review-queue" aria-busy={busy}>
      <div className="review-tabs" role="group" aria-label="تصفية المراجعات">
        {(Object.keys(filters) as Filter[]).map((key) => (
          <button
            key={key}
            type="button"
            aria-pressed={filter === key}
            disabled={busy}
            onClick={() => {
              setFilter(key);
              setSelected("");
              setNotice("");
              setError("");
            }}
          >
            {filters[key]}{" "}
            <b>{number(items.filter((row) => matches(row, key)).length)}</b>
          </button>
        ))}
        <button
          type="button"
          disabled={busy}
          onClick={() => setReload((v) => v + 1)}
        >
          <RefreshCw size={15} />
          تحديث القائمة
        </button>
      </div>
      {(notice || error) && (
        <p ref={result} tabIndex={-1} role={error ? "alert" : "status"}>
          {error || notice}
        </p>
      )}
      {!item ? (
        !error && (
          <p>{busy ? "جارٍ تحميل المراجعات…" : "لا توجد أزواج في هذه الفئة."}</p>
        )
      ) : (
        <>
          <label className="review-selection">
            اختر الزوج
            <select
              disabled={busy}
              value={item.review_id}
              onChange={(e) => {
                setSelected(e.target.value);
                setNotice("");
                setError("");
              }}
            >
              {visible.map((row, i) => (
                <option key={row.review_id} value={row.review_id}>
                  {number(i + 1)} · {row.left.title}
                </option>
              ))}
            </select>
          </label>
          <PairEvidence pair={item} />
          {item.question && <p className="review-question">{item.question}</p>}
          <div className="review-comparison">
            <ListingCard listing={item.left} onOpen={onOpen} />
            <ListingCard listing={item.right} onOpen={onOpen} />
          </div>
          {item.history.length > 0 && (
            <details className="review-history">
              <summary>سجل القرارات ({number(item.history.length)})</summary>
              {item.history
                .slice()
                .reverse()
                .map((entry, i) => (
                  <p key={i}>
                    <strong>{actions[entry.status]}</strong> ·{" "}
                    {formatDate(entry.decided_at, true)}
                    <br />
                    <bdi>{entry.note}</bdi>
                  </p>
                ))}
            </details>
          )}
          <DecisionForm
            key={item.review_id + ":" + item.version}
            item={item}
            save={save}
            busy={busy}
          />
        </>
      )}
    </div>
  );
}

function ListingCard({ listing, onOpen }: { listing: Listing; onOpen: Open }) {
  const url = listing.official_url;
  return (
    <article>
      <strong>
        <bdi>{sourceNames[listing.source_id] || listing.source_id}</bdi>
      </strong>
      <h3 dir="auto">{listing.title}</h3>
      <dl>
        <dt>الجهة</dt>
        <dd dir="auto">{listing.provider || "غير محددة"}</dd>
        <dt>الدرجة</dt>
        <dd>
          {listing.degrees.map((d) => degreeLabels[d]).join("، ") ||
            "غير محددة"}
        </dd>
        <dt>الدورة</dt>
        <dd dir="auto">{listing.cycle || "غير محددة"}</dd>
        <dt>الموعد</dt>
        <dd dir="auto">
          {listing.deadline_text || listing.deadline || "غير محدد"}
        </dd>
      </dl>
      <footer>
        <button
          className="button outline compact"
          type="button"
          onClick={() => onOpen(listing.id)}
        >
          عرض التفاصيل
        </button>
        {url && /^https?:\/\//i.test(url) && (
          <a href={url} rel="noreferrer" target="_blank">
            الرابط الرسمي <ExternalLink size={14} />
          </a>
        )}
      </footer>
    </article>
  );
}

function DecisionForm({
  item,
  busy,
  save,
}: {
  item: Item;
  busy: boolean;
  save: (input: Decision) => void;
}) {
  const [choice, setChoice] = useState<Status>();
  const [note, setNote] = useState("");
  const options: Status[] =
    item.status === "pending"
      ? ["approved", "distinct", "deferred"]
      : item.status === "deferred"
        ? ["approved", "distinct", "pending"]
        : ["pending"];
  return (
    <form
      onSubmit={(e) => {
        e.preventDefault();
        if (!busy && choice && note.trim())
          save({
            review_id: item.review_id,
            version: item.version,
            status: choice,
            note: note.trim(),
          });
      }}
    >
      <fieldset disabled={busy}>
        <legend>قرار المراجعة</legend>
        <p>
          أكّد التكرار فقط إذا كان الإعلانان للمنحة نفسها وفي جولة التقديم نفسها.
          يُحفظ الربط محليًا ويظلّ الإعلانان منفصلين في الفهرس.
        </p>
        <div className="review-actions">
          {options.map((status) => (
            <label key={status}>
              <input
                type="radio"
                name="decision"
                value={status}
                checked={choice === status}
                onChange={() => setChoice(status)}
              />
              {actions[status]}
            </label>
          ))}
        </div>
        <label className="review-note">
          سبب القرار
          <textarea
            dir="auto"
            value={note}
            maxLength={500}
            rows={2}
            required
            onChange={(e) => setNote(e.target.value)}
            placeholder="اذكر الدليل أو ما يحتاج إلى تحقّق"
          />
        </label>
        <button
          className="button primary"
          disabled={!choice || !note.trim()}
          type="submit"
        >
          {busy ? "جارٍ الحفظ…" : "حفظ القرار"}
        </button>
      </fieldset>
    </form>
  );
}
