import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { request } from "../api";
import { formatDate } from "../labels";
import { SourceActivity } from "./SourceActivity";

vi.mock("../api", () => ({ isSavedCatalogue: true, request: vi.fn() }));
afterEach(cleanup);

const savedAt = "2026-12-14T09:00:00Z";
const success = "2026-12-13T15:00:00Z";
const source = {
  id: "iefa",
  name: "IEFA",
  url: "https://www.iefa.org/",
  adapter: true,
  snapshot: { last_fetched_at: savedAt, count: 80 },
  last_run: null,
};

it("shows the captured run and stream without promising another collection", async () => {
  vi.mocked(request).mockResolvedValueOnce({
    saved_at: savedAt,
    sources: [
      {
        ...source,
        last_run: { status: "partial", last_success_at: success, records: 7 },
      },
    ],
    schedule: {
      interval_seconds: 21600,
      run_started_at: "2026-12-14T08:00:00Z",
      last_finished_at: "2026-12-14T08:30:00Z",
      next_run_at: "2026-12-14T14:00:00Z",
      scheduler_connected: true,
    },
    streaming: {
      processed_events: 330,
      invalid_events: 0,
      windows: [
        {
          source_id: "iefa",
          event_type: "updated",
          window_start: success,
          count: 4,
        },
      ],
    },
  });
  render(<SourceActivity />);
  expect((await screen.findByText(/نشاط محفوظ/)).textContent).toContain(
    formatDate(savedAt, true),
  );
  expect(screen.getByText("جمع جزئي")).toBeInTheDocument();
  expect(screen.getByRole("cell", { name: "7" })).toBeInTheDocument();
  expect(screen.getAllByRole("cell")[2].textContent).toBe(
    formatDate(success, true),
  );
  expect(screen.getByText(/330 حدثًا/)).toBeInTheDocument();
  expect(screen.getByText("تحديث")).toBeInTheDocument();
  expect(screen.getByText(/فاصل الجمع/)).toHaveTextContent("6 ساعات");
  expect(screen.queryByText(/الجمع التالي المتوقع/)).toBeNull();
});

it("keeps records-only catalogues free of invented activity", async () => {
  vi.mocked(request).mockResolvedValueOnce({
    sources: [source],
    streaming: null,
  });
  render(<SourceActivity />);
  expect(await screen.findByRole("cell", { name: "80" })).toBeInTheDocument();
  expect(screen.getByText("آخر رصد محفوظ")).toBeInTheDocument();
  expect(screen.queryByText("الحالة عند الحفظ")).toBeNull();
  expect(screen.queryByText("جدول الجمع المحفوظ")).toBeNull();
  expect(screen.queryByText("المعالجة المتدفقة")).toBeNull();
});

it("shows deferred official checks alongside a successful collection", async () => {
  vi.mocked(request).mockResolvedValueOnce({
    saved_at: savedAt,
    sources: [
      {
        ...source,
        last_run: { status: "ok", records: 29, verification_deferred: 1 },
      },
    ],
    streaming: null,
  });
  render(<SourceActivity />);
  expect(await screen.findByText("تم الجمع")).toBeInTheDocument();
  expect(screen.getByText(/التحقق الرسمي مؤجّل/)).toHaveTextContent("1");
});
