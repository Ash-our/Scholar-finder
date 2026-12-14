import { lazy, Suspense, useEffect, useState } from "react";
import type { MouseEvent as ReactMouseEvent } from "react";
import { Map as MapIcon, List, RefreshCw } from "lucide-react";
import {
  readProfile,
  request,
  isSavedCatalogue,
  storeProfile,
  useCatalogue,
  useCountryOverview,
} from "./api";
import type { Filters, MapGroup, Metadata, Profile } from "./types";
import { formatDate } from "./labels";
import { AppHeader, readTab, type AppTab } from "./components/AppHeader";
import { ExploreFilters } from "./components/ExploreFilters";
import { ScholarshipList } from "./components/ScholarshipList";
import { ProfileForm } from "./components/ProfileForm";
import { ScholarshipDetail } from "./components/ScholarshipDetail";
import { Insights } from "./components/Insights";
import { SourceActivity } from "./components/SourceActivity";
import { LiveActivity } from "./components/LiveActivity";
import { HostedLive } from "./components/HostedLive";
import { LocalSetup } from "./components/LocalSetup";
import type { CatalogueStatus } from "./components/LocalStopButton";

const ScholarshipMap = lazy(() => import("./components/ScholarshipMap"));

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
      <AppHeader
        tab={tab}
        setTab={setTab}
        profile={profile}
        setProfileOpen={setProfileOpen}
        canStopLocal={canStopLocal}
        onStopped={(catalogue, device) => setLocalStopped({ catalogue, device })}
      />
      {metadata?.mode === "replay" && (
        <div className="replay-banner" role="status">
          وضع إعادة البث: هذه بيانات لقطة محفوظة، وتوقيت الأحداث تجريبي.
        </div>
      )}
      {browsing ? (
        <main className="explore-page">
          <ExploreFilters
            saved={tab === "saved"}
            data={data}
            currentFilters={currentFilters}
            metadata={metadata}
            changeFilters={changeFilters}
            hasFilters={hasFilters}
            profile={profile}
            clearProfile={clearProfile}
            university={university}
            clearFilters={clearFilters}
          />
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
