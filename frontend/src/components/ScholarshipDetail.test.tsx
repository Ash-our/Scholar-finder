import { cleanup, render, screen } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { request } from "../api";
import { ScholarshipDetail } from "./ScholarshipDetail";

vi.mock("../api", () => ({ request: vi.fn() }));
afterEach(cleanup);

it("keeps the dialog open and updates the same listing across catalogue revisions", async () => {
  HTMLDialogElement.prototype.showModal = function () {
    this.open = true;
  };
  const listing = {
    id: "award",
    title: "Engineering fellowship",
    countries: ["GB"],
    degrees: ["master"],
    fields: [],
    nationalities: [],
    excluded_nationalities: [],
    placements: [],
    minimum_gpa: null,
    source_url: "https://example.org/award",
    funding: "full",
  };
  vi.mocked(request)
    .mockResolvedValueOnce({ ...listing, application_state: "open" })
    .mockRejectedValueOnce(new Error("لم تعد المنحة متاحة"))
    .mockResolvedValueOnce({ ...listing, application_state: "closed" });

  const detail = (revision: number) => (
    <ScholarshipDetail
      id={listing.id}
      catalogueRevision={revision}
      onClose={vi.fn()}
    />
  );
  const { rerender } = render(detail(0));
  const dialog = screen.getByRole("dialog");
  expect(await screen.findByText("مفتوح حاليًا")).toBeInTheDocument();
  rerender(detail(1));
  expect(await screen.findByRole("alert")).toHaveTextContent(
    "لم تعد المنحة متاحة",
  );
  expect(screen.queryByText("مفتوح حاليًا")).toBeNull();
  rerender(detail(2));
  expect(await screen.findByText("مغلق")).toBeInTheDocument();
  expect(screen.queryByRole("alert")).toBeNull();
  expect(screen.getByRole("dialog")).toBe(dialog);
});
