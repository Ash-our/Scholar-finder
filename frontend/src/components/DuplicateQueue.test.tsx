import {
  cleanup,
  fireEvent,
  render,
  screen,
  waitFor,
} from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { request } from "../api";
import { DuplicateQueue } from "./DuplicateQueue";

vi.mock("../api", () => ({ request: vi.fn() }));
afterEach(() => {
  cleanup();
  vi.resetAllMocks();
});

const left = {
  id: "finder-a",
  source_id: "finder",
  title: "President's PhD Scholarship",
  official_url: "https://example.org/award",
  provider: "Imperial",
  degrees: ["phd"],
  deadline: "2027-03-01",
  deadline_text: "March round",
  cycle: "2027",
};
const item = {
  review_id: "key",
  question: "هل تختلف الجولة؟",
  status: "pending",
  version: 0,
  history: [],
  left,
  right: {
    ...left,
    id: "other",
    source_id: "scholarpal",
    title: "January scholarship",
    deadline: null,
    deadline_text: "January round",
    cycle: null,
  },
  reason: "official_url",
  deadline: "different_days",
  cycle: "unknown",
};
const saved = {
  ...item,
  status: "approved",
  version: 1,
  history: [
    {
      status: "approved",
      note: "Same call",
      decided_at: "2026-12-26T13:00:00Z",
    },
  ],
};

it("starts with uncertain pairs, shows evidence and saves only a deliberate decision", async () => {
  vi.mocked(request)
    .mockResolvedValueOnce({
      items: [{ ...item, question: null, review_id: "other" }, item],
    })
    .mockResolvedValueOnce({ items: [saved] });
  const onOpen = vi.fn();
  render(<DuplicateQueue onOpen={onOpen} />);
  expect(await screen.findByText(item.question)).toBeVisible();
  expect(screen.getByText("March round")).toBeVisible();
  expect(screen.getByText("January round")).toBeVisible();
  fireEvent.click(screen.getAllByRole("button", { name: /عرض التفاصيل/ })[1]);
  expect(onOpen).toHaveBeenCalledWith("other");
  const save = screen.getByRole("button", { name: "حفظ القرار" });
  expect(save).toBeDisabled();
  fireEvent.click(screen.getByLabelText("تأكيد التكرار"));
  expect(save).toBeDisabled();
  fireEvent.change(screen.getByLabelText("سبب القرار"), {
    target: { value: "  Same call  " },
  });
  fireEvent.click(save);
  expect(await screen.findByRole("status")).toHaveTextContent("حُفظ");
  await waitFor(() => expect(screen.getByRole("status")).toHaveFocus());
  const [route, init] = vi.mocked(request).mock.calls[1];
  expect(route).toBe("/local/duplicate-reviews");
  expect(init?.headers).toMatchObject({ "X-ScholarFinder-Action": "review" });
  expect(JSON.parse(String(init?.body))).toEqual({
    review_id: "key",
    version: 0,
    status: "approved",
    note: "Same call",
  });
  fireEvent.click(screen.getByRole("button", { name: /تكرار مؤكّد/ }));
  expect(screen.getByText("Same call")).toBeInTheDocument();
  expect(screen.getByLabelText("إعادة فتح المراجعة")).toBeInTheDocument();
  expect(screen.queryByLabelText("تأكيد التكرار")).toBeNull();
});

it("keeps drafts and avoids optimistic approval after a conflict", async () => {
  vi.mocked(request)
    .mockResolvedValueOnce({ items: [item] })
    .mockRejectedValueOnce(new Error("تغيّر القرار"));
  render(<DuplicateQueue onOpen={vi.fn()} />);
  fireEvent.click(await screen.findByLabelText("إبقاء الإعلانين منفصلين"));
  fireEvent.change(screen.getByLabelText("سبب القرار"), {
    target: { value: "Other deadline" },
  });
  fireEvent.click(screen.getByRole("button", { name: "حفظ القرار" }));
  expect(await screen.findByRole("alert")).toHaveTextContent("تغيّر القرار");
  await waitFor(() => expect(screen.getByRole("alert")).toHaveFocus());
  expect(screen.getByLabelText("سبب القرار")).toHaveValue("Other deadline");
  expect(screen.getByRole("button", { name: /تحديث القائمة/ })).toBeEnabled();
});
