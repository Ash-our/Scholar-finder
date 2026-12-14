import { act, cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, beforeEach, expect, it, vi } from "vitest";
import { LocalStopButton } from "./LocalStopButton";

HTMLDialogElement.prototype.showModal = function () {
  this.open = true;
};
HTMLDialogElement.prototype.close = function () {
  this.open = false;
};

const request = vi.fn<typeof fetch>();
const stopped = vi.fn();

beforeEach(() => {
  vi.useFakeTimers();
  vi.stubGlobal("fetch", request);
  render(<LocalStopButton onStopped={stopped} />);
  fireEvent.click(screen.getByRole("button", { name: "إيقاف النسخة المحلية" }));
});

afterEach(() => {
  cleanup();
  vi.useRealTimers();
  vi.unstubAllGlobals();
  vi.resetAllMocks();
});

async function confirm() {
  await act(async () => {
    fireEvent.click(screen.getByRole("button", { name: "حفظ وإيقاف" }));
  });
}

async function tick(ms: number) {
  await act(async () => {
    await vi.advanceTimersByTimeAsync(ms);
  });
}

it("dismisses the confirmation while saving and verifies shutdown in the background", async () => {
  let accept!: (value: Response) => void;
  request
    .mockImplementationOnce(() => new Promise((resolve) => { accept = resolve; }))
    .mockRejectedValueOnce(new Error("connection interrupted"))
    .mockResolvedValueOnce(new Response(null, { status: 503 }))
    .mockRejectedValue(new DOMException("disconnected", "NetworkError"));
  await confirm();
  expect(screen.queryByRole("dialog")).toBeNull();
  expect(screen.getByRole("status")).toHaveTextContent("جارٍ الحفظ");
  await act(async () => accept(
    Response.json({status: "stopping", catalogue: "saved", device: "example"}, {status: 202}),
  ));
  expect(request).toHaveBeenCalledWith(
    "/api/local/stop",
    expect.objectContaining({
      method: "POST",
      mode: "same-origin",
      headers: { "X-ScholarFinder-Action": "stop" },
    }),
  );
  expect(screen.queryByRole("dialog")).toBeNull();
  expect(screen.getByRole("status")).toHaveTextContent("جارٍ الإيقاف");
  await tick(1500);
  expect(request).toHaveBeenLastCalledWith(
    "/api/health",
    expect.objectContaining({ cache: "no-store" }),
  );
  expect(stopped).not.toHaveBeenCalled();
  await tick(500);
  expect(stopped).toHaveBeenCalledExactlyOnceWith("saved", "example");
});

it("allows retry after an unconfirmed request without claiming success", async () => {
  request
    .mockRejectedValueOnce(new Error("offline"))
    .mockResolvedValueOnce(new Response(null, { status: 403 }));
  await confirm();
  expect(screen.getByRole("alert")).toHaveTextContent("تعذّر تأكيد");
  await confirm();
  expect(screen.getByRole("alert")).toHaveTextContent("تعذّر إيقاف");
  expect(stopped).not.toHaveBeenCalled();
  expect(request).toHaveBeenCalledTimes(2);
});

it("stops polling when the API stays reachable and offers another attempt", async () => {
  request
    .mockResolvedValueOnce(Response.json({ status: "stopping" }, { status: 202 }))
    .mockResolvedValue(new Response());
  await confirm();
  await tick(31_000);
  expect(stopped).not.toHaveBeenCalled();
  const calls = request.mock.calls.length;
  await tick(5000);
  expect(request).toHaveBeenCalledTimes(calls);
  fireEvent.click(screen.getByRole("button", { name: "إعادة المحاولة" }));
  expect(screen.getByRole("alert")).toHaveTextContent("تأكيد الإيقاف");
});
