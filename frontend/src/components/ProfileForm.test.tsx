import { afterEach, describe, expect, it, vi } from "vitest";
import { cleanup, fireEvent, render, screen } from "@testing-library/react";
import { countryName } from "../labels";
import { ProfileForm } from "./ProfileForm";

HTMLDialogElement.prototype.showModal = function () {
  this.open = true;
};
afterEach(cleanup);

async function choose(label: string, option: string) {
  const trigger = screen.getByRole("combobox", { name: label });
  fireEvent.keyDown(trigger, { key: "ArrowDown" });
  const item = await screen.findByRole("option", { name: option });
  fireEvent.pointerDown(item, { pointerType: "mouse" });
  fireEvent.click(item);
}

describe("optional student profile", () => {
  it("submits nationality, GPA basis and intended degree through named controls", async () => {
    const submit = vi.fn();
    render(
      <ProfileForm
        profile={null}
        metadata={{
          countries: [{ code: "PS", name: "Palestine" }],
          fields: [],
          degrees: ["master"],
        }}
        onSubmit={submit}
        onClose={() => {}}
      />,
    );
    await choose("الجنسية", countryName("PS"));
    await choose("المرحلة التي تريد دراستها", "ماجستير");
    await choose("التخصص المطلوب", "الهندسة");
    await choose("مقياس المعدل", "من 4");
    fireEvent.change(
      screen.getByLabelText("المعدل الأكاديمي", { exact: true }),
      { target: { value: "3.7" } },
    );
    fireEvent.submit(screen.getByRole("form", { name: "معلومات الطالب" }));
    expect(submit).toHaveBeenCalledWith({
      nationality: "PS",
      degree: "master",
      field: "engineering",
      gpa: 3.7,
      gpa_scale: 4,
      preferred_countries: [],
    });
  });

  it("accepts a global destination and a custom GPA basis", async () => {
    const submit = vi.fn();
    render(
      <ProfileForm
        profile={{
          nationality: "PS",
          degree: "master",
          field: "engineering",
          gpa: 17,
          gpa_scale: 20,
          preferred_countries: [],
        }}
        metadata={{
          countries: [
            { code: "PS", name: "Palestine" },
            { code: "JP", name: "Japan" },
          ],
          fields: [],
          degrees: ["master"],
        }}
        onSubmit={submit}
        onClose={() => {}}
      />,
    );
    expect(screen.getByLabelText("مقياس معدل آخر")).toHaveValue(20);
    await choose("إضافة دولة مفضلة", "اليابان");
    fireEvent.submit(screen.getByRole("form", { name: "معلومات الطالب" }));
    expect(submit).toHaveBeenCalledWith(
      expect.objectContaining({
        gpa: 17,
        gpa_scale: 20,
        preferred_countries: ["JP"],
      }),
    );
  });
});
