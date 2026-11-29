package scholarshipmap

import ujson.{Arr, Obj}

object SourceRegister {
  // Advisory references remain visible and are never represented as active adapters.
  val sources: Seq[Obj] = Seq(
    Obj("id" -> "scholars4dev", "name" -> "Scholars4dev", "url" -> "https://www.scholars4dev.com/", "adapter" -> true, "note" -> "إعلانات منح فردية من صفحتين عامتين؛ تحفظ مواعيد المنح منفصلة عن مواعيد القبول"),
    Obj("id" -> "official", "name" -> "برامج الجامعات الرسمية", "url" -> "https://www.intermaths.eu/?Itemid=450", "adapter" -> true, "note" -> "قراءة مباشرة لصفحات البرامج الرسمية؛ رابط كل جهة وأدلة التحقق في تفاصيل المنحة"),
    Obj("id" -> "finder", "name" -> "مبادرة منح غزة", "url" -> "https://scholarship-finder.fly.dev/lite", "adapter" -> true),
    Obj("id" -> "iefa", "name" -> "IEFA", "url" -> "https://www.iefa.org/scholarships", "adapter" -> true),
    Obj("id" -> "scholarpal", "name" -> "ScholarPal", "url" -> "https://scholarpal.io/scholarships-for-palestinians", "adapter" -> true),
    Obj("id" -> "daad", "name" -> "DAAD", "url" -> "https://www2.daad.de/deutschland/stipendium/datenbank/en/21148-scholarship-database/", "adapter" -> false),
    Obj("id" -> "amideast", "name" -> "Amideast", "url" -> "https://www.amideast.org/west-bank/find-a-scholarship", "adapter" -> true),
    Obj("id" -> "erasmus", "name" -> "إيراسموس موندوس", "url" -> "https://www.eacea.ec.europa.eu/scholarships/erasmus-mundus-catalogue_en", "adapter" -> false),
    Obj("id" -> "turkiye", "name" -> "المنح التركية", "url" -> "https://www.turkiyeburslari.gov.tr/scholarshipsprograms", "adapter" -> false),
    Obj("id" -> "chevening", "name" -> "تشيفنينغ فلسطين", "url" -> "https://www.chevening.org/scholarship/palestine/", "adapter" -> false),
    Obj("id" -> "bseisu", "name" -> "مؤسسة بسيسو", "url" -> "https://www.bseisufoundation.org/scholarships", "adapter" -> false),
    Obj("id" -> "goldsmiths", "name" -> "جامعة غولدسميث", "url" -> "https://www.gold.ac.uk/fees-funding/scholarships/palestinian-scholarship/", "adapter" -> false),
    Obj("id" -> "mastersportal", "name" -> "Mastersportal", "url" -> "https://www.mastersportal.com/search/scholarships/master", "adapter" -> false, "note" -> "الوصول الآلي غير متاح في الفحص الأولي"),
    Obj("id" -> "facebook", "name" -> "Amideast على Facebook", "url" -> "https://www.facebook.com/AMIDEASTWB/", "adapter" -> false, "note" -> "مرجع؛ نعتمد موقع Amideast الرسمي")
  )
  val fields: Seq[String] = Seq("computer_science", "engineering", "business", "medicine", "natural_sciences", "social_sciences", "arts", "law", "education", "agriculture", "all")
  val degrees: Seq[String] = Seq("bachelor", "master", "phd", "postdoc", "research", "other")
  // ISO 3166 names pinned to the existing public metadata contract.
  private val countryData = """AF|Afghanistan
AX|Åland Islands
AL|Albania
DZ|Algeria
AS|American Samoa
AD|Andorra
AO|Angola
AI|Anguilla
AQ|Antarctica
AG|Antigua and Barbuda
AR|Argentina
AM|Armenia
AW|Aruba
AU|Australia
AT|Austria
AZ|Azerbaijan
BS|Bahamas
BH|Bahrain
BD|Bangladesh
BB|Barbados
BY|Belarus
BE|Belgium
BZ|Belize
BJ|Benin
BM|Bermuda
BT|Bhutan
BO|Bolivia, Plurinational State of
BQ|Bonaire, Sint Eustatius and Saba
BA|Bosnia and Herzegovina
BW|Botswana
BV|Bouvet Island
BR|Brazil
IO|British Indian Ocean Territory
BN|Brunei Darussalam
BG|Bulgaria
BF|Burkina Faso
BI|Burundi
CV|Cabo Verde
KH|Cambodia
CM|Cameroon
CA|Canada
KY|Cayman Islands
CF|Central African Republic
TD|Chad
CL|Chile
CN|China
CX|Christmas Island
CC|Cocos (Keeling) Islands
CO|Colombia
KM|Comoros
CG|Congo
CD|Congo, The Democratic Republic of the
CK|Cook Islands
CR|Costa Rica
CI|Côte d'Ivoire
HR|Croatia
CU|Cuba
CW|Curaçao
CY|Cyprus
CZ|Czechia
DK|Denmark
DJ|Djibouti
DM|Dominica
DO|Dominican Republic
EC|Ecuador
EG|Egypt
SV|El Salvador
GQ|Equatorial Guinea
ER|Eritrea
EE|Estonia
SZ|Eswatini
ET|Ethiopia
FK|Falkland Islands (Malvinas)
FO|Faroe Islands
FJ|Fiji
FI|Finland
FR|France
GF|French Guiana
PF|French Polynesia
TF|French Southern Territories
GA|Gabon
GM|Gambia
GE|Georgia
DE|Germany
GH|Ghana
GI|Gibraltar
GR|Greece
GL|Greenland
GD|Grenada
GP|Guadeloupe
GU|Guam
GT|Guatemala
GG|Guernsey
GN|Guinea
GW|Guinea-Bissau
GY|Guyana
HT|Haiti
HM|Heard Island and McDonald Islands
VA|Holy See (Vatican City State)
HN|Honduras
HK|Hong Kong
HU|Hungary
IS|Iceland
IN|India
ID|Indonesia
IR|Iran, Islamic Republic of
IQ|Iraq
IE|Ireland
IM|Isle of Man
IL|Israel
IT|Italy
JM|Jamaica
JP|Japan
JE|Jersey
JO|Jordan
KZ|Kazakhstan
KE|Kenya
KI|Kiribati
KP|Korea, Democratic People's Republic of
KR|Korea, Republic of
KW|Kuwait
KG|Kyrgyzstan
LA|Lao People's Democratic Republic
LV|Latvia
LB|Lebanon
LS|Lesotho
LR|Liberia
LY|Libya
LI|Liechtenstein
LT|Lithuania
LU|Luxembourg
MO|Macao
MG|Madagascar
MW|Malawi
MY|Malaysia
MV|Maldives
ML|Mali
MT|Malta
MH|Marshall Islands
MQ|Martinique
MR|Mauritania
MU|Mauritius
YT|Mayotte
MX|Mexico
FM|Micronesia, Federated States of
MD|Moldova, Republic of
MC|Monaco
MN|Mongolia
ME|Montenegro
MS|Montserrat
MA|Morocco
MZ|Mozambique
MM|Myanmar
NA|Namibia
NR|Nauru
NP|Nepal
NL|Netherlands
NC|New Caledonia
NZ|New Zealand
NI|Nicaragua
NE|Niger
NG|Nigeria
NU|Niue
NF|Norfolk Island
MK|North Macedonia
MP|Northern Mariana Islands
NO|Norway
OM|Oman
PK|Pakistan
PW|Palau
PS|Palestine, State of
PA|Panama
PG|Papua New Guinea
PY|Paraguay
PE|Peru
PH|Philippines
PN|Pitcairn
PL|Poland
PT|Portugal
PR|Puerto Rico
QA|Qatar
RE|Réunion
RO|Romania
RU|Russian Federation
RW|Rwanda
BL|Saint Barthélemy
SH|Saint Helena, Ascension and Tristan da Cunha
KN|Saint Kitts and Nevis
LC|Saint Lucia
MF|Saint Martin (French part)
PM|Saint Pierre and Miquelon
VC|Saint Vincent and the Grenadines
WS|Samoa
SM|San Marino
ST|Sao Tome and Principe
SA|Saudi Arabia
SN|Senegal
RS|Serbia
SC|Seychelles
SL|Sierra Leone
SG|Singapore
SX|Sint Maarten (Dutch part)
SK|Slovakia
SI|Slovenia
SB|Solomon Islands
SO|Somalia
ZA|South Africa
GS|South Georgia and the South Sandwich Islands
SS|South Sudan
ES|Spain
LK|Sri Lanka
SD|Sudan
SR|Suriname
SJ|Svalbard and Jan Mayen
SE|Sweden
CH|Switzerland
SY|Syrian Arab Republic
TW|Taiwan, Province of China
TJ|Tajikistan
TZ|Tanzania, United Republic of
TH|Thailand
TL|Timor-Leste
TG|Togo
TK|Tokelau
TO|Tonga
TT|Trinidad and Tobago
TN|Tunisia
TR|Türkiye
TM|Turkmenistan
TC|Turks and Caicos Islands
TV|Tuvalu
UG|Uganda
UA|Ukraine
AE|United Arab Emirates
GB|United Kingdom
US|United States
UM|United States Minor Outlying Islands
UY|Uruguay
UZ|Uzbekistan
VU|Vanuatu
VE|Venezuela, Bolivarian Republic of
VN|Viet Nam
VG|Virgin Islands, British
VI|Virgin Islands, U.S.
WF|Wallis and Futuna
EH|Western Sahara
YE|Yemen
ZM|Zambia
ZW|Zimbabwe"""
  def countries: Arr = Arr.from(countryData.linesIterator.map { line =>
    val pair = line.split("\\|", 2)
    Obj("code" -> pair(0), "name" -> pair(1))
  }.toSeq.sortBy(_("name").str))
}
