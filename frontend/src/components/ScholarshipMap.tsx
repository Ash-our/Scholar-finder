import { useEffect, useState } from "react";
import { MapContainer, TileLayer, ZoomControl } from "react-leaflet";
import type { Countries } from "../country-geometry";
import { fetchJson } from "../api";
import { CountryContent, type MapProps } from "./CountryContent";

export default function ScholarshipMap(props: MapProps) {
  const [borders, setBorders] = useState<Countries>();
  const [error, setError] = useState("");
  const [tileError, setTileError] = useState(false);
  useEffect(() => {
    const controller = new AbortController();
    fetchJson<Countries>("/data/countries.geojson", {
      signal: controller.signal,
    })
      .then((value: Countries) => {
        if (!controller.signal.aborted) setBorders(value);
      })
      .catch((reason) => {
        if (!controller.signal.aborted) setError(reason.message);
      });
    return () => controller.abort();
  }, []);
  return (
    <section
      className="map-pane country-map"
      aria-label="خريطة الدول والجامعات"
      dir="ltr"
    >
      <MapContainer
        center={[25, 10]}
        zoom={2}
        minZoom={1}
        maxZoom={15}
        zoomControl={false}
        maxBounds={[
          [-85, -180],
          [85, 180],
        ]}
        maxBoundsViscosity={0.8}
      >
        <TileLayer
          url="https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png"
          maxZoom={18}
          attribution='&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> · <a href="https://www.naturalearthdata.com/">Natural Earth</a>'
          eventHandlers={{ tileerror: () => setTileError(true) }}
        />
        <ZoomControl position="topleft" />
        <CountryContent {...props} borders={borders} />
      </MapContainer>
      {(error || tileError) && (
        <p className="tile-warning" dir="rtl">
          {error || "تعذر تحميل بعض بلاطات الخريطة؛ القائمة تبقى متاحة."}
        </p>
      )}
      {props.selectedCountry && !borders && !error && (
        <p className="map-loading" dir="rtl">
          جارٍ تحميل حدود الدول…
        </p>
      )}
      <div className="map-legend" dir="rtl">
        <span className="legend-pin" />
        {props.selectedCountry
          ? "البنفسجي يحدد الدولة المختارة · مواقع الجامعات تقريبية بحسب المصدر"
          : "اختر دولة لعرض جامعاتها وفرصها"}
        {props.selectedCountry && <span>حدود مرجعية تقريبية</span>}
      </div>
    </section>
  );
}
