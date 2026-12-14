import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { afterEach, expect, it, vi } from "vitest";
import { HostedLive } from "./HostedLive";
import { LocalSetup } from "./LocalSetup";

afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

it("offers Linux on desktop Linux and keeps Windows available", async () => {
  vi.spyOn(navigator, "userAgent", "get").mockReturnValue("X11; Linux x86_64");
  vi.stubGlobal("fetch", async () => Response.json({ available: true }));
  render(<LocalSetup />);
  expect(screen.getByRole("link", { name: /تحميل مشغّل Linux/ })).toHaveAttribute(
    "href", "/downloads/scholar-finder-linux.py",
  );
  expect(screen.getByText("python3 scholar-finder-linux.py")).toBeVisible();
  const local = screen.getByRole("link", { name: /افتح التطبيق/ });
  expect(local).toHaveAttribute("href", "http://127.0.0.1:8080/");
  fireEvent.click(screen.getByRole("button", { name: "Windows" }));
  expect(await screen.findByRole("link", { name: /تحميل مشغّل Windows/ })).toHaveAttribute(
    "href", "/downloads/scholar-finder-windows.exe",
  );
  expect(local).toHaveAttribute("href", "http://127.0.0.1:8000/");
});

it.each([
  ["X11; Linux x86_64", "http://127.0.0.1:8080/#live"],
  ["Windows NT 10.0", "scholarfinder://live"],
])("uses the correct live link on %s", (platform, link) => {
  vi.spyOn(navigator, "userAgent", "get").mockReturnValue(platform);
  render(<HostedLive />);
  expect(screen.getByRole("link", { name: /افتح البث/ })).toHaveAttribute("href", link);
});
