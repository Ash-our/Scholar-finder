import { cleanup, fireEvent, render, screen, within } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { request } from "../api";
import { LiveActivity } from "./LiveActivity";

vi.mock("../api", () => ({ request: vi.fn() }));
afterEach(cleanup);

it("keeps the full clock together and expands only the selected event's Kafka details", async () => {
  const event = {
    event_id: "one",
    title: "Twente",
    source_id: "twente",
    event_type: "updated",
    observed_at: "2026-12-14T17:56:09Z",
    processed_at: "2026-12-14T17:56:15Z",
    transport: { topic: "scholarships.launcher.raw", partition: 0, offset: 124 },
  };
  vi.mocked(request).mockResolvedValue({
    events: [event, { ...event, event_id: "two", transport: null }],
  });
  render(<LiveActivity onOpen={vi.fn()} />);
  const toggle = await screen.findByRole("button", { name: "تفاصيل المعالجة" });
  const row = toggle.closest("tr")!;
  const times = row.querySelectorAll("time");
  expect(Array.from(times, (time) => time.dateTime)).toEqual([
    event.observed_at,
    event.processed_at,
  ]);
  for (const time of times) {
    expect(time).toHaveTextContent(/\d{2}\/\d{2}\/\d{4}/);
    expect(time.querySelector("span")).toHaveTextContent(/\d+:\d+:\d+\s*[صم]/);
  }

  const panel = document.getElementById(toggle.getAttribute("aria-controls")!)!;
  expect(toggle).toHaveAttribute("aria-expanded", "false");
  expect(panel).toHaveAttribute("aria-hidden", "true");
  fireEvent.click(toggle);
  expect(toggle).toHaveAttribute("aria-expanded", "true");
  expect(within(panel).getAllByRole("term").map((term) => term.textContent)).toEqual([
    "Kafka topic",
    "Partition",
    "Offset",
  ]);
  expect(within(panel).getAllByRole("definition").map((item) => item.textContent)).toEqual([
    event.transport.topic,
    "0",
    "124",
  ]);
  fireEvent.click(toggle);
  expect(toggle).toHaveAttribute("aria-expanded", "false");
  expect(panel).toHaveAttribute("aria-hidden", "true");
});
