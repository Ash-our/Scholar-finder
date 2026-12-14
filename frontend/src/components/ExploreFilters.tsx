import { FilterX, X } from "lucide-react";
import { isSavedCatalogue } from "../api";
import { countryName, formatDate, number } from "../labels";
import type { CatalogueResponse, Filters, MapGroup, Metadata, Profile } from "../types";
import { FiltersBar } from "./FiltersBar";

export function ExploreFilters({
  saved,
  data,
  currentFilters,
  metadata,
  changeFilters,
  hasFilters,
  profile,
  clearProfile,
  university,
  clearFilters,
}: {
  saved: boolean;
  data: CatalogueResponse | null;
  currentFilters: Filters;
  metadata: Metadata | null;
  changeFilters: (next: Partial<Filters>) => void;
  hasFilters: boolean;
  profile: Profile | null;
  clearProfile: () => void;
  university: MapGroup | null | undefined;
  clearFilters: () => void;
}) {
  return (
    <>
      {isSavedCatalogue && (
        <section
          className="saved-catalogue-banner"
          aria-label="تاريخ الفهرس المحفوظ"
        >
          <div>
            <strong>الفهرس المحفوظ</strong>
            {data && (
              <time dateTime={data.generated_at}>
                {formatDate(data.generated_at, true)}
              </time>
            )}
          </div>
          <p>
            يتحدّث الفهرس عند اختيار «حفظ وإيقاف» من جهاز معتمد. تحقّق من الموعد والشروط لدى الجهة المانحة.
          </p>
        </section>
      )}
      <section className="intro sr-only">
        <h1>فرصتك القادمة، على الخريطة</h1>
        <p>
          استكشف المنح الدراسية حول العالم، وخصص النتائج حسب دراستك وطموحك.
        </p>
      </section>
      <FiltersBar
        filters={currentFilters}
        metadata={metadata}
        saved={saved}
        onChange={changeFilters}
      />
      {data && currentFilters.status === "discover" && (
        <p className="discovery-notice">
          <strong>
            {number(data.status_counts.open || 0)} مفتوحة موثّقة
          </strong>
          <span>
            نعرض أيضًا الفرص المحتملة، مع تمييز ما يحتاج تأكيد الموعد
            والشروط. المغلقة مستبعدة.
          </span>
          <button
            className="text-button"
            onClick={() => changeFilters({ status: "open" })}
          >
            المفتوحة الموثّقة فقط
          </button>
        </p>
      )}
      {hasFilters && (
        <div className="active-filters" aria-label="الفلاتر النشطة">
          {profile && (
            <span>
              نتائج مخصصة حسب معلوماتك{" "}
              <button onClick={clearProfile} aria-label="إلغاء التخصيص">
                <X size={15} />
              </button>
            </span>
          )}
          {currentFilters.country && (
            <span>
              {countryName(currentFilters.country)}
              <button
                onClick={() =>
                  changeFilters({ country: "", placement: "", bbox: "" })
                }
                aria-label="إزالة فلتر الدولة"
              >
                <X size={15} />
              </button>
            </span>
          )}
          {currentFilters.placement && (
            <span>
              <span dir="auto">
                {university?.name || "الجامعة المحددة"}
              </span>
              <button
                onClick={() => changeFilters({ placement: "" })}
                aria-label="إزالة فلتر الجامعة"
              >
                <X size={15} />
              </button>
            </span>
          )}
          {currentFilters.bbox && (
            <span>
              نطاق الخريطة المحدد
              <button
                onClick={() => changeFilters({ bbox: "" })}
                aria-label="إلغاء نطاق الخريطة"
              >
                <X size={15} />
              </button>
            </span>
          )}
          <button
            className="clear-all-filters"
            onClick={clearFilters}
            aria-label="مسح جميع الفلاتر"
          >
            <FilterX size={15} />
            مسح الفلاتر
          </button>
        </div>
      )}
    </>
  );
}
