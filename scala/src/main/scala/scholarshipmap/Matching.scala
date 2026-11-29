package scholarshipmap

import scala.collection.mutable.ArrayBuffer
import ujson.{Arr, Obj, Value}

/** Eligibility is conservative; the score ranks preferences, not admission probability. */
object Matching {
  def recommend(record: Obj, profile: Obj): Obj = {
    def strings(value: Obj, key: String): Seq[String] = value.obj.get(key).map(_.arr.toSeq.map(_.str)).getOrElse(Seq.empty)
    def number(value: Obj, key: String): Option[Double] = value.obj.get(key).filter(_ != ujson.Null).map(_.num)
    val reasons, unknown, excluded = ArrayBuffer.empty[String]
    val nationality = profile("nationality").str
    val nationalities = strings(record, "nationalities")
    if (strings(record, "excluded_nationalities").contains(nationality)) excluded += "الجنسية مستثناة من هذه المنحة"
    else if (nationalities.isEmpty) unknown += "الجنسية المطلوبة غير محددة في المصدر"
    else if (!nationalities.contains("*") && !nationalities.contains(nationality)) excluded += "الجنسية لا تطابق الجنسيات المذكورة"
    else reasons += "الجنسية ضمن الفئات المذكورة"
    val degrees = strings(record, "degrees")
    if (degrees.isEmpty) unknown += "المرحلة الدراسية بحاجة تحقق"
    else if (!degrees.contains(profile("degree").str)) excluded += "المرحلة الدراسية لا تطابق طلبك"
    else reasons += "المرحلة الدراسية مطابقة"
    val fields = strings(record, "fields")
    val fieldMatch = fields.contains(profile("field").str) || fields.contains("all")
    if (fields.isEmpty) unknown += "التخصصات المتاحة غير محددة"
    else if (!fieldMatch) excluded += "التخصص ليس ضمن المجالات المذكورة"
    else reasons += "التخصص ضمن المجالات المتاحة"
    val minimum = number(record, "minimum_gpa")
    val gpa = number(profile, "gpa")
    if (minimum.isEmpty) unknown += "لم يذكر المصدر حدًا واضحًا للمعدل"
    else if (gpa.isEmpty) unknown += "أدخل معدلك لفحص شرط المعدل"
    else if (number(record, "gpa_scale") != number(profile, "gpa_scale")) unknown += "مقياس المعدل مختلف؛ يلزم الرجوع لمعادلة الجهة المانحة"
    else if (gpa.get < minimum.get) excluded += "المعدل أقل من الحد المعلن"
    else reasons += "المعدل يحقق الحد المعلن"
    val preferred = strings(profile, "preferred_countries")
    val countryMatch = preferred.toSet.intersect(strings(record, "countries").toSet).nonEmpty
    if (countryMatch) reasons += "الوجهة ضمن دولك المفضلة"
    val fieldScore = if (fields.contains("all") && !fields.contains(profile("field").str)) 0.65 else if (fieldMatch) 1.0 else 0.0
    val score = if (preferred.nonEmpty) 70 * fieldScore + (if (countryMatch) 30 else 0) else 100 * fieldScore
    unknown ++= strings(record, "extra_requirements")
    Obj("compatible" -> excluded.isEmpty, "status" -> (if (excluded.nonEmpty) "excluded" else if (unknown.nonEmpty) "potential" else "matched"),
      "score" -> (math.round(score * 10).toDouble / 10), "reasons" -> Arr.from(reasons),
      "uncertainties" -> Arr.from(unknown.distinct), "excluded_reasons" -> Arr.from(excluded))
  }
}
