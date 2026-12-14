import { lazy, Suspense, useEffect, useState } from "react";
import type { MouseEvent as ReactMouseEvent } from "react";
import {
  BookOpen,
  Compass,
  SlidersHorizontal,
  Map as MapIcon,
  List,
  X,
  RefreshCw,
  Activity,
  FilterX,
  Download,
} from "lucide-react";
import {
  readProfile,
  request,
  isSavedCatalogue,
  storeProfile,
  useCatalogue,
  useCountryOverview,
} from "./api";
import type { Filters, MapGroup, Metadata, Profile } from "./types";
import { countryName, formatDate, number } from "./labels";
import { FiltersBar } from "./components/FiltersBar";
import { ScholarshipList } from "./components/ScholarshipList";
import { ProfileForm } from "./components/ProfileForm";
import { ScholarshipDetail } from "./components/ScholarshipDetail";
import { Insights } from "./components/Insights";
import { SourceActivity } from "./components/SourceActivity";
import { LiveActivity } from "./components/LiveActivity";
import { HostedLive } from "./components/HostedLive";
import { LocalSetup } from "./components/LocalSetup";
import { LocalStopButton, type CatalogueStatus } from "./components/LocalStopButton";

const ScholarshipMap = lazy(() => import("./components/ScholarshipMap"));
const mainTabs = [
  { id: "explore", label: "استكشف المنح" },
  { id: "insights", label: "نظرة على الفرص" },
  { id: "sources", label: "نشاط المصادر" },
  { id: "live", label: "البث المباشر" },
] as const;
type AppTab = (typeof mainTabs)[number]["id"] | "saved" | "download";

function readTab(): AppTab {
  const hash = window.location.hash.slice(1);
  if (isSavedCatalogue && (hash === "saved" || hash === "download"))
    return hash;
  return (
    mainTabs.find(({ id }) => id === hash)?.id ??
    (/^\/live\/?$/.test(window.location.pathname) ? "live" : "explore")
  );
}

const INITIAL_FILTERS: Filters = {
  q: "",
  country: "",
  degree: "",
  field: "",
  funding: "",
  status: "discover",
  sort: "deadline",
  placement: "",
  bbox: "",
};

export default function App() {
  const [tab, setTab] = useState<AppTab>(readTab);
  const [filters, setFilters] = useState<Filters>(INITIAL_FILTERS);
  const [savedFilters, setSavedFilters] = useState<Filters>({
    ...INITIAL_FILTERS,
    status: "all",
  });
  const browsing = tab === "explore" || tab === "saved";
  const currentFilters = tab === "saved" ? savedFilters : filters;
  const updateFilters = tab === "saved" ? setSavedFilters : setFilters;
  const [profile, setProfile] = useState<Profile | null>(() =>
    isSavedCatalogue ? null : readProfile(),
  );
  const [metadata, setMetadata] = useState<Metadata | null>(null);
  const [localStopped, setLocalStopped] = useState<{
    catalogue: CatalogueStatus;
    device?: string;
  } | null>(null);
  const [profileOpen, setProfileOpen] = useState(false);
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [hoveredId, setHoveredId] = useState<string | null>(null);
  const [mobileView, setMobileView] = useState<"map" | "list">("map");
  const [page, setPage] = useState(0);
  const [refresh, setRefresh] = useState(0);
  const [mapFocus, setMapFocus] = useState<{
    sequence: number;
    country: string;
  } | null>(null);
  const { data, error, loading } = useCatalogue(
    currentFilters,
    profile,
    page,
    refresh,
    browsing && !localStopped,
  );
  const countryOverview = useCountryOverview(
    currentFilters,
    profile,
    isSavedCatalogue ? refresh : 0,
    browsing && !localStopped,
  );
  useEffect(() => {
    if (!isSavedCatalogue) return;
    let checking = false;
    async function check() {
      if (checking || document.hidden) return;
      checking = true;
      try {
        const { refreshSavedCatalogue } = await import("./saved-catalogue");
        if (await refreshSavedCatalogue()) setRefresh((value) => value + 1);
      } catch {
        // Keep the displayed snapshot when offline.
      } finally {
        checking = false;
      }
    }
    window.addEventListener("focus", check);
    window.addEventListener("hashchange", check);
    return () => {
      window.removeEventListener("focus", check);
      window.removeEventListener("hashchange", check);
    };
  }, []);
  useEffect(() => {
    const updateTab = () => {
      setTab(readTab());
      setPage(0);
      setSelectedId(null);
    };
    window.addEventListener("hashchange", updateTab);
    return () => window.removeEventListener("hashchange", updateTab);
  }, []);
  useEffect(() => {
    const controller = new AbortController();
    request<Metadata>("/meta", { signal: controller.signal })
      .then(setMetadata)
      .catch(() => {});
    return () => controller.abort();
  }, []);
  function changeFilters(next: Partial<Filters>) {
    if (next.country && next.country !== currentFilters.country)
      setMapFocus((previous) => ({
        sequence: (previous?.sequence || 0) + 1,
        country: next.country!,
      }));
    updateFilters((previous) => ({ ...previous, ...next }));
    setPage(0);
  }
  function personalize(next: Profile) {
    setProfile(next);
    storeProfile(next);
    setPage(0);
    setProfileOpen(false);
    window.location.hash = "explore";
    setTab("explore");
  }
  function clearProfile() {
    setProfile(null);
    storeProfile(null);
    setPage(0);
  }
  function selectGroup(group: MapGroup) {
    changeFilters({ country: group.country, placement: group.id, bbox: "" });
  }
  function clearFilters() {
    updateFilters(
      tab === "saved" ? { ...INITIAL_FILTERS, status: "all" } : INITIAL_FILTERS,
    );
    setProfile(null);
    storeProfile(null);
    setPage(0);
  }
  function showWorld() {
    changeFilters({ country: "", placement: "", bbox: "" });
    setMapFocus((previous) => ({
      sequence: (previous?.sequence || 0) + 1,
      country: "",
    }));
  }
  function backgroundClick(event: ReactMouseEvent<HTMLDivElement>) {
    if (!browsing || profileOpen || selectedId) return;
    const target = event.target as HTMLElement;
    if (
      target.closest(
        "button,a,input,textarea,label,summary,dialog,[role='search'],[role='listbox'],.leaflet-container,.results-pane,.active-filters,.discovery-notice,.mobile-view-switch,.saved-catalogue-banner",
      )
    )
      return;
    clearFilters();
  }
  const university = currentFilters.placement
    ? (countryOverview?.groups || data?.map.groups || []).find(
        (group) => group.id === currentFilters.placement,
      )
    : null;
  const hasFilters =
    !!profile ||
    Object.entries(INITIAL_FILTERS).some(
      ([key, value]) =>
        currentFilters[key as keyof Filters] !==
        (tab === "saved" && key === "status" ? "all" : value),
    );
  const canStopLocal =
    metadata?.local_stop_available === true &&
    window.top === window.self &&
    ["127.0.0.1", "localhost", "[::1]"].includes(window.location.hostname);
  if (localStopped) {
    return (
      <main className="local-stopped" dir="rtl">
        <h1>تم إيقاف النسخة المحلية</h1>
        <p role="status">
          {{
            published: "حُفظ الفهرس على جهازك وحُدّث الفهرس العام ونشاط المصادر للجميع.",
            saved: "حُفظ الفهرس على جهازك فقط. أرسل رمز الجهاز لمالك المشروع لاعتماده، ثم احفظ مجددًا.",
            pending: "حُفظ الفهرس على جهازك. تعذّر تأكيد النشر، أعد المحاولة عند الإيقاف القادم.",
            failed: "تعذّر حفظ نسخة جديدة من الفهرس. بياناتك المحلية ما زالت محفوظة.",
            skipped: "بياناتك محفوظة على جهازك. حدّث المشغّل لتفعيل النشر.",
          }[localStopped.catalogue]}
        </p>
        {localStopped.device && (
          <label>
            رمز اعتماد الجهاز
            <input readOnly dir="ltr" value={localStopped.device} onFocus={(event) => event.target.select()} />
          </label>
        )}
        <a
          className="button primary"
          href="https://scholar-finder.pages.dev/#saved"
        >
          افتح الفهرس المحفوظ
        </a>
      </main>
    );
  }
  return (
    <div
      className={`app-shell ${browsing ? "is-exploring" : ""}`}
      dir="rtl"
      onClick={backgroundClick}
    >
      <header className="app-header">
        <button
          className="brand"
          onClick={() => {
            window.location.hash = "explore";
            setTab("explore");
          }}
          aria-label="خريطة المنح، الصفحة الرئيسية"
        >
          <span className="brand-mark">
            <BookOpen />
            <Compass />
          </span>
          <strong>خريطة المنح</strong>
        </button>
        <nav aria-label="التنقل الرئيسي" className="site-nav">
          {mainTabs.map(({ id, label }) => (
            <a
              key={id}
              href={`#${id}`}
              aria-current={tab === id ? "page" : undefined}
            >
              {id === "live" && <Activity size={16} />}
              {label}
            </a>
          ))}
        </nav>
        {isSavedCatalogue ? (
          <div className="catalogue-actions">
            <a
              className="button outline"
              href="#saved"
              aria-current={tab === "saved" ? "page" : undefined}
            >
              الفهرس المحفوظ
            </a>
            <a
              className="button outline"
              href="#download"
              aria-current={tab === "download" ? "page" : undefined}
            >
              <Download size={17} />
              حمّل وشغّل محليًا
            </a>
          </div>
        ) : (
          <div className="local-header-actions">
            <button
              className="button outline profile-button"
              aria-label={profile ? "تعديل معلوماتي" : "خصص فرصك"}
              onClick={() => setProfileOpen(true)}
            >
              <SlidersHorizontal size={20} />
              {profile ? "تعديل معلوماتي" : "خصص فرصك"}
            </button>
            {canStopLocal && (
              <LocalStopButton onStopped={(catalogue, device) => setLocalStopped({ catalogue, device })} />
            )}
          </div>
        )}
      </header>
      {metadata?.mode === "replay" && (
        <div className="replay-banner" role="status">
          وضع إعادة البث: هذه بيانات لقطة محفوظة، وتوقيت الأحداث تجريبي.
        </div>
      )}
      {browsing ? (
        <main className="explore-page">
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
            saved={tab === "saved"}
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
          <div className="mobile-view-switch" aria-label="طريقة عرض النتائج">
            <button
              aria-pressed={mobileView === "map"}
              onClick={() => setMobileView("map")}
            >
              <MapIcon size={17} />
              الخريطة
            </button>
            <button
              aria-pressed={mobileView === "list"}
              onClick={() => setMobileView("list")}
            >
              <List size={17} />
              القائمة
            </button>
          </div>
          <div className="workspace">
            <div
              className={
                mobileView !== "list"
                  ? "list-area mobile-pane-hidden"
                  : "list-area"
              }
            >
              <ScholarshipList
                data={data}
                loading={loading}
                error={error}
                sort={currentFilters.sort}
                page={page}
                onSort={(sort) => changeFilters({ sort })}
                onPage={setPage}
                onOpen={setSelectedId}
                onHover={setHoveredId}
                onUnverified={
                  tab === "saved"
                    ? () => changeFilters({ status: "unverified" })
                    : undefined
                }
                onReset={clearFilters}
                onRetry={() => setRefresh((value) => value + 1)}
              />
            </div>
            <div
              className={
                mobileView !== "map"
                  ? "map-area mobile-pane-hidden"
                  : "map-area"
              }
            >
              <Suspense
                fallback={
                  <div className="map-placeholder">جارٍ تحميل الخريطة…</div>
                }
              >
                <ScholarshipMap
                  data={data?.map}
                  overview={countryOverview}
                  selectedCountry={currentFilters.country}
                  selectedPlacement={currentFilters.placement}
                  focusRequest={mapFocus}
                  hoveredId={hoveredId}
                  onCountry={(country) => {
                    changeFilters({ country, placement: "", bbox: "" });
                    setMobileView("map");
                  }}
                  onSelect={selectGroup}
                  onClear={clearFilters}
                  onWorld={showWorld}
                />
              </Suspense>
            </div>
          </div>
          <footer className="explore-footer">
            <span>
              التقديم يتم عبر الجهات المانحة. التفاصيل غير المؤكدة مميزة داخل كل
              فرصة.
            </span>
            <span>
              <RefreshCw size={13} />
              {data?.last_fetched_at
                ? `آخر بيانات مجموعة: ${formatDate(data.last_fetched_at, true)}`
                : "بانتظار بيانات المصادر"}
            </span>
          </footer>
        </main>
      ) : tab === "download" ? (
        <LocalSetup />
      ) : tab === "insights" ? (
        <Insights key={refresh} onOpen={setSelectedId} filters={filters} profile={profile} />
      ) : tab === "live" ? (
        isSavedCatalogue ? (
          <HostedLive />
        ) : (
          <LiveActivity onOpen={setSelectedId} />
        )
      ) : (
        <SourceActivity key={refresh} />
      )}
      {profileOpen && (
        <ProfileForm
          profile={profile}
          metadata={metadata}
          onSubmit={personalize}
          onClose={() => setProfileOpen(false)}
        />
      )}
      {selectedId && (
        <ScholarshipDetail
          key={selectedId}
          id={selectedId}
          cached={data?.items.find((record) => record.id === selectedId)}
          onClose={() => setSelectedId(null)}
        />
      )}
    </div>
  );
}
