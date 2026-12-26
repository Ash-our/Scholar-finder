import type { Metadata, Scholarship } from "./types";

export const degreeLabels: Record<string, string> = {
  bachelor: "بكالوريوس",
  master: "ماجستير",
  phd: "دكتوراه",
  postdoc: "ما بعد الدكتوراه",
  research: "بحث علمي",
  other: "مرحلة أخرى",
};
export const fieldLabels: Record<string, string> = {
  computer_science: "علوم الحاسوب",
  technology: "التقنية",
  engineering: "الهندسة",
  business: "الأعمال والإدارة",
  medicine: "الطب والعلوم الصحية",
  natural_sciences: "العلوم الطبيعية",
  social_sciences: "العلوم الاجتماعية",
  arts: "الآداب والفنون",
  law: "القانون",
  education: "التربية والتعليم",
  agriculture: "الزراعة والبيئة",
  all: "جميع التخصصات",
};
export const fundingLabels: Record<string, string> = {
  full: "تمويل كامل",
  partial: "تمويل جزئي",
  tuition: "رسوم دراسية",
  stipend: "مخصصات مالية",
  unknown: "التمويل غير محدد",
};
export const statusLabels: Record<string, string> = {
  discover: "الحالية والمحتملة",
  open: "مفتوح حاليًا",
  upcoming: "يفتح قريبًا",
  closed: "مغلق",
  unverified: "بحاجة تحقق",
  all: "كل الحالات",
};
const regions = new Intl.DisplayNames(["ar"], { type: "region" });
export function countryName(code: string) {
  return regions.of(code) || code;
}
export function countryOptions(metadata: Metadata | null) {
  return (metadata?.countries ?? [])
    .map(({ code }) => ({ value: code, label: countryName(code) }))
    .sort((a, b) => a.label.localeCompare(b.label, "ar"));
}
export const number = (value: number) =>
  new Intl.NumberFormat("ar-u-nu-latn").format(value);
const calendar = new Intl.DateTimeFormat("en-GB");
const clock = (timeStyle: "short" | "medium") =>
  new Intl.DateTimeFormat("ar-PS-u-nu-latn", { timeStyle });
const minutes = clock("short");
const seconds = clock("medium");

export function formatDate(
  value: string | null | undefined,
  withTime = false,
  withSeconds = false,
) {
  if (!value) return "غير متوفر";
  const date = new Date(value.length === 10 ? value + "T12:00:00Z" : value);
  if (Number.isNaN(date.valueOf())) return "غير متوفر";
  const day = value.length === 10 ? value.split("-").reverse().join("/") : calendar.format(date);
  if (!withTime) return day;
  const time = (withSeconds ? seconds : minutes).format(date).replace(/\s/g, "\u00a0");
  return `${day} في\u00a0${time}`;
}
export const titleOf = (record: Scholarship) => record.title_ar || record.title;

export const sourceNames: Record<string, string> = {
  finder: "مبادرة منح غزة",
  iefa: "IEFA",
  scholarpal: "ScholarPal",
  official: "جهة رسمية",
  scholars4dev: "Scholars4dev",
  amideast: "Amideast",
  hohenheim: "جامعة هوهنهايم",
  euroculture: "Euroculture",
  bilkent: "جامعة بيلكنت",
  bristol: "جامعة بريستول",
  "cambridge-trust": "Cambridge Trust",
  goldsmiths: "جامعة غولدسميث",
  ucl: "University College London",
  american: "American University",
  twente: "جامعة توينتي",
};
