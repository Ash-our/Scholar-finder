import { useMemo, useState } from "react";
import {
  Search,
  MapPin,
  GraduationCap,
  Coins,
  CalendarDays,
  SlidersHorizontal,
} from "lucide-react";
import type { Filters, Metadata } from "../types";
import {
  countryOptions,
  degreeLabels,
  fundingLabels,
  statusLabels,
} from "../labels";
import { Dropdown } from "./Dropdown";

const savedStatuses: Filters["status"][] = [
  "discover",
  "open",
  "upcoming",
  "closed",
  "unverified",
  "all",
];
const homeStatuses = savedStatuses.filter(
  (status) => status !== "closed" && status !== "unverified",
);

export function FiltersBar({
  filters,
  metadata,
  saved,
  onChange,
}: {
  filters: Filters;
  metadata: Metadata | null;
  saved: boolean;
  onChange: (value: Partial<Filters>) => void;
}) {
  const [expanded, setExpanded] = useState(false);
  const countries = useMemo(
    () => [{ value: "", label: "كل الدول" }, ...countryOptions(metadata)],
    [metadata],
  );
  return (
    <div
      className={`filters-bar ${expanded ? "filters-expanded" : ""}`}
      role="search"
      aria-label="تصفية المنح"
    >
      <label className="search-field">
        <Search size={22} />
        <input
          type="search"
          value={filters.q}
          maxLength={120}
          aria-label="ابحث عن منحة أو جامعة"
          placeholder="ابحث عن منحة أو جامعة"
          onChange={(e) => onChange({ q: e.target.value })}
        />
      </label>
      <button
        className="button outline mobile-filter-toggle"
        aria-expanded={expanded}
        aria-controls="scholarship-filter-options"
        onClick={() => setExpanded((value) => !value)}
      >
        <SlidersHorizontal size={17} />
        الفلاتر
      </button>
      <div className="filter-options" id="scholarship-filter-options">
        <Dropdown
          label="الدولة"
          icon={MapPin}
          value={filters.country}
          onChange={(country) => onChange({ country, placement: "" })}
          options={countries}
        />
        <Dropdown
          label="الدرجة الدراسية"
          icon={GraduationCap}
          value={filters.degree}
          onChange={(degree) => onChange({ degree })}
          options={[
            { value: "", label: "كل الدرجات" },
            ...Object.entries(degreeLabels).map(([value, label]) => ({
              value,
              label,
            })),
          ]}
        />
        <Dropdown
          label="نوع التمويل"
          icon={Coins}
          value={filters.funding}
          onChange={(funding) => onChange({ funding })}
          options={[
            { value: "", label: "كل أنواع التمويل" },
            ...Object.entries(fundingLabels).map(([value, label]) => ({
              value,
              label,
            })),
          ]}
        />
        <Dropdown
          label="حالة التقديم"
          icon={CalendarDays}
          value={filters.status}
          onChange={(status) => onChange({ status })}
          options={(saved ? savedStatuses : homeStatuses).map((value) => ({
            value,
            label: statusLabels[value],
          }))}
        />
      </div>
    </div>
  );
}
