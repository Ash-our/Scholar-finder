package scholarshipmap

import ujson.{Arr, Obj}

object SourceRegister {
  val sources: Seq[Obj] = Seq(
    Obj("id" -> "scholars4dev", "name" -> "Scholars4dev", "url" -> "https://www.scholars4dev.com/", "adapter" -> true, "note" -> "إعلانات منح فردية من صفحتين عامتين؛ تحفظ مواعيد المنح منفصلة عن مواعيد القبول"),
    Obj("id" -> "official", "name" -> "برامج الجامعات الرسمية", "url" -> "https://www.intermaths.eu/?Itemid=450", "adapter" -> true, "note" -> "قراءة مباشرة لصفحات البرامج الرسمية؛ رابط كل جهة وأدلة التحقق في تفاصيل المنحة"),
    Obj("id" -> "finder", "name" -> "مبادرة منح غزة", "url" -> "https://scholarship-finder.fly.dev/lite", "adapter" -> true),
    Obj("id" -> "iefa", "name" -> "IEFA", "url" -> "https://www.iefa.org/scholarships", "adapter" -> true),
    Obj("id" -> "scholarpal", "name" -> "ScholarPal", "url" -> "https://scholarpal.io/scholarships-for-palestinians", "adapter" -> true),
    Obj("id" -> "amideast", "name" -> "Amideast", "url" -> "https://www.amideast.org/west-bank/find-a-scholarship", "adapter" -> true)
  ) ++ collectors.AwardPages.pages.map { page =>
    Obj("id" -> page.id, "name" -> page.provider, "url" -> page.url, "adapter" -> true, "note" -> page.title)
  }
  val fields: Seq[String] = Seq("computer_science", "engineering", "business", "medicine", "natural_sciences", "social_sciences", "arts", "law", "education", "agriculture", "all")
  val degrees: Seq[String] = Seq("bachelor", "master", "phd", "postdoc", "research", "other")
  // ISO 3166 names pinned to the existing public metadata contract.
  def countries: Arr = CountryRegister.countries
}
