import { Activity, BookOpen, Compass, Download, SlidersHorizontal } from "lucide-react";
import { isSavedCatalogue } from "../api";
import type { Profile } from "../types";
import { LocalStopButton, type CatalogueStatus } from "./LocalStopButton";

const mainTabs = [
  { id: "explore", label: "استكشف المنح" },
  { id: "insights", label: "نظرة على الفرص" },
  { id: "sources", label: "نشاط المصادر" },
  { id: "live", label: "البث المباشر" },
] as const;
export type AppTab = (typeof mainTabs)[number]["id"] | "saved" | "download";

export function readTab(): AppTab {
  const hash = window.location.hash.slice(1);
  if (isSavedCatalogue && (hash === "saved" || hash === "download"))
    return hash;
  return (
    mainTabs.find(({ id }) => id === hash)?.id ??
    (/^\/live\/?$/.test(window.location.pathname) ? "live" : "explore")
  );
}

export function AppHeader({
  tab,
  setTab,
  profile,
  setProfileOpen,
  canStopLocal,
  onStopped,
}: {
  tab: AppTab;
  setTab: (tab: AppTab) => void;
  profile: Profile | null;
  setProfileOpen: (open: boolean) => void;
  canStopLocal: boolean;
  onStopped: (catalogue: CatalogueStatus, device?: string) => void;
}) {
  return (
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
            <LocalStopButton onStopped={onStopped} />
          )}
        </div>
      )}
    </header>
  );
}
