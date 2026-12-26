import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { CrossSourceReview } from "./CrossSourceReview";

afterEach(cleanup);

const pair = {
  left_id: "finder-a",
  right_id: "scholarpal-b",
  left_title: "Salam Scholarship",
  right_title: "منحة سلام",
  left_source: "finder",
  right_source: "scholarpal",
  reason: "official_url",
  deadline: "different_days",
  cycle: "unknown",
} as const;

it("shows the full snapshot count, uncertainty and two independent detail actions", () => {
  const onOpen = vi.fn();
  render(
    <CrossSourceReview
      review={{ pairs: 22, scope: "full_snapshot", examples: [pair] }}
      onOpen={onOpen}
    />,
  );
  expect(screen.getByText(/الفهرس الكامل/)).toBeInTheDocument();
  fireEvent.click(screen.getByText(/عرض 1 من 22/));
  expect(screen.getByText(/الرابط الرسمي/)).toBeInTheDocument();
  expect(screen.getByText(/موعدان مختلفان/)).toBeInTheDocument();
  expect(screen.getByText(/سنة التقديم غير مؤكدة/)).toBeInTheDocument();
  fireEvent.click(screen.getByRole("button", { name: /Salam Scholarship/ }));
  fireEvent.click(screen.getByRole("button", { name: /منحة سلام/ }));
  expect(onOpen.mock.calls).toEqual([["finder-a"], ["scholarpal-b"]]);
});

it("does not show a review queue without a batch or candidates", () => {
  const { container, rerender } = render(
    <CrossSourceReview onOpen={vi.fn()} />,
  );
  expect(container).toBeEmptyDOMElement();
  rerender(
    <CrossSourceReview
      review={{ pairs: 0, scope: "full_snapshot", examples: [] }}
      onOpen={vi.fn()}
    />,
  );
  expect(container).toBeEmptyDOMElement();
});
