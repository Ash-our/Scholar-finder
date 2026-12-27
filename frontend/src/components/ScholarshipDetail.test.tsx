import type { Scholarship } from "../types";
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { request } from "../api";
import { ScholarshipDetail } from "./ScholarshipDetail";

vi.mock("../api", () => ({ request: vi.fn() }));
afterEach(cleanup);

it("shows the route and aid instructions for a single listing without exposing internal evidence", async () => {
  HTMLDialogElement.prototype.showModal = function () {
    this.open = true;
  };
  vi.mocked(request).mockResolvedValueOnce({
    id: "aid",
    title: "Student aid",
    application_state: "unverified",
    countries: [],
    degrees: ["bachelor"],
    fields: [],
    nationalities: [],
    excluded_nationalities: [],
    placements: [],
    minimum_gpa: null,
    source_url: "https://example.org/aid",
    funding: "unknown",
    deadline: "2027-01-05",
    deadline_confidence: "confirmed",
    deadline_text: "القبول العادي\nتعطلت خدمة CSS. موعد المساعدة 1 شباط.",
    verification_note: "Review evidence hash",
  });
  render(
    <ScholarshipDetail id="aid" catalogueRevision={0} onClose={vi.fn()} />,
  );
  expect(await screen.findByText(/القبول العادي/)).toBeVisible();
  expect(screen.getByText(/تعطلت خدمة CSS/)).toBeVisible();
  expect(screen.queryByText(/Review evidence/)).toBeNull();
});

it("switches between originals without transferring status, evidence, matches or links", async () => {
  HTMLDialogElement.prototype.showModal = function () {
    this.open = true;
  };
  const lead: Scholarship = {
    id: "a",
    source_record_id: "1",
    title_ar: null,
    cycle: "2027",
    description: "",
    eligibility_text: "",
    gpa_scale: null,
    extra_requirements: [],
    opens_at: null,
    open_evidence: "accepting_applications",
    reported_status: "open",
    fetched_at: "2026-12-26T09:00:00Z",
    source_checked_at: null,
    identity_resolved: true,
    added_at: null,
    updated_at: null,
    first_streamed_at: null,
    last_event_id: null,
    last_observed_at: null,
    ingestion_mode: null,
    source_id: "finder",
    title: "University grant",
    provider: "Provider",
    countries: [],
    degrees: [],
    fields: [],
    nationalities: [],
    excluded_nationalities: [],
    placements: [],
    minimum_gpa: null,
    funding: "full",
    source_url: "https://example.org/source-a",
    official_url: "https://example.org/apply-a",
    application_state: "open",
    deadline: "2027-01-08",
    deadline_text: "Contact supervisor first",
    deadline_confidence: "confirmed",
    deadline_timezone: "Europe/Dublin",
    verification_note: "Provider confirmed applications",
    official_verified_at: "2026-12-26T09:00:00Z",
    match: {
      compatible: true,
      status: "matched",
      score: 90,
      excluded_reasons: [],
      reasons: ["Profile matches A"],
      uncertainties: [],
    },
  };
  const second: Scholarship = {
    ...lead,
    id: "b",
    source_id: "scholarpal",
    title: "Second source title",
    match: undefined,
    source_url: "https://example.org/source-b",
    official_url: "https://example.org/apply-b",
    application_state: "unverified",
    verification_note: "Awaiting confirmation",
    official_verified_at: null,
    deadline: "2027-02-02T23:59:00Z",
    deadline_text: "Forms due in February",
  };
  vi.mocked(request).mockResolvedValueOnce({
    ...lead,
    related_listings: [second],
  });
  render(
    <ScholarshipDetail
      id="a"
      catalogueRevision={1}
      cached={lead}
      onClose={vi.fn()}
    />,
  );
  const switchTo = await screen.findByRole("button", { name: /ScholarPal/ });
  expect(screen.getByText("Profile matches A")).toBeVisible();
  expect(screen.getByText("Provider confirmed applications")).toBeVisible();
  expect(screen.getByText("Contact supervisor first")).toBeVisible();
  expect(screen.getByText("Europe/Dublin")).toBeVisible();
  fireEvent.click(switchTo);
  expect(switchTo).toHaveAttribute("aria-pressed", "true");
  expect(screen.getByText("Forms due in February")).toBeVisible();
  expect(
    screen.getByText("02/02/2027", { selector: ".detail-facts strong" }),
  ).toBeVisible();
  expect(screen.getByText("Awaiting confirmation")).toBeVisible();
  expect(screen.queryByText("Profile matches A")).toBeNull();
  expect(screen.queryByText("Provider confirmed applications")).toBeNull();
  expect(
    screen.getByRole("link", { name: "عرض الإعلان الأصلي" }),
  ).toHaveAttribute("href", second.source_url);
  expect(
    screen.getByRole("link", { name: "زيارة الصفحة الرسمية" }),
  ).toHaveAttribute("href", second.official_url);
  fireEvent.click(screen.getByRole("button", { name: /مبادرة منح غزة/ }));
  expect(screen.getByText("Contact supervisor first")).toBeVisible();
});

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
