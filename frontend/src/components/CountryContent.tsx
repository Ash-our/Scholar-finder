import { useEffect, useMemo, useState } from "react";
import L from "leaflet";
import {
  countryAtPoint,
  type Countries,
  type CountryFeature,
} from "../country-geometry";
import { GeoJSON, Marker, Tooltip, useMap, useMapEvents } from "react-leaflet";
import { Globe2, GraduationCap, LocateFixed } from "lucide-react";
import type { MapData, MapGroup } from "../types";
import { countryName, number } from "../labels";
import { UniversityMarkers } from "./UniversityMarkers";
import countryReference from "../../../data/countries.json";

const countryCenters = countryReference.countries as Record<
  string,
  { name: string; lat: number; lon: number }
>;

export interface MapProps {
  data: MapData | undefined;
  overview: MapData | undefined;
  selectedCountry: string;
  selectedPlacement: string;
  focusRequest: { sequence: number; country: string } | null;
  hoveredId: string | null;
  onCountry: (code: string) => void;
  onSelect: (group: MapGroup) => void;
  onClear: () => void;
  onWorld: () => void;
}

function focusBounds(feature: CountryFeature): L.LatLngBounds {
  const full = L.geoJSON(feature).getBounds();
  if (
    feature.geometry.type !== "MultiPolygon" ||
    full.getEast() - full.getWest() < 35
  )
    return full;
  const parts = feature.geometry.coordinates.map((coordinates) =>
    L.geoJSON({
      ...feature,
      geometry: { type: "Polygon", coordinates },
    } as CountryFeature).getBounds(),
  );
  return (
    parts.sort(
      (a, b) =>
        (b.getEast() - b.getWest()) * (b.getNorth() - b.getSouth()) -
        (a.getEast() - a.getWest()) * (a.getNorth() - a.getSouth()),
    )[0] || full
  );
}

export function CountryContent({
  data,
  overview,
  selectedCountry,
  selectedPlacement,
  focusRequest,
  hoveredId,
  onCountry,
  onSelect,
  onClear,
  onWorld,
  borders,
}: MapProps & { borders: Countries | undefined }) {
  const map = useMap();
  useMapEvents({
    click(event) {
      const target = event.originalEvent?.target as HTMLElement | null;
      if (
        target?.closest(
          ".leaflet-marker-icon,.leaflet-popup,.leaflet-control,.country-map-toolbar,.country-location-note,.map-legend",
        )
      )
        return;
      if (!borders) return;
      map.closePopup();
      const country = countryAtPoint(
        borders,
        event.latlng.lat,
        event.latlng.lng,
        selectedCountry,
      );
      if (country) onCountry(country);
      else onClear();
    },
  });
  const summaries = overview?.countries || data?.countries || [];
  const [zoom, setZoom] = useState(map.getZoom());
  useEffect(() => {
    const changed = () => setZoom(map.getZoom());
    map.on("zoomend", changed);
    return () => {
      map.off("zoomend", changed);
    };
  }, [map]);
  const tagPositions = useMemo(() => {
    const occupied: L.Point[] = [];
    const positions = new Map<string, L.LatLng>();
    // Reveal close neighbours as the user zooms in. Every visible tag stays
    // anchored to the country's real reference coordinate, never displaced.
    for (const row of [...summaries].sort(
      (a, b) =>
        b.listing_count - a.listing_count || a.country.localeCompare(b.country),
    )) {
      const center = countryCenters[row.country];
      if (!center) continue;
      const origin = map.project([center.lat, center.lon], zoom);
      if (
        occupied.some(
          (other) =>
            Math.abs(origin.x - other.x) < 70 &&
            Math.abs(origin.y - other.y) < 46,
        )
      )
        continue;
      occupied.push(origin);
      positions.set(row.country, L.latLng(center.lat, center.lon));
    }
    return positions;
  }, [summaries, map, zoom]);
  const counts = useMemo(
    () => new Map(summaries.map((row) => [row.country, row])),
    [summaries],
  );
  const universities = (overview?.groups || data?.groups || []).filter(
    (place) =>
      place.country === selectedCountry && place.precision !== "country",
  );
  const selected = counts.get(selectedCountry);
  const selectedFeature = borders?.features.find(
    (feature) => feature.properties.iso_a2 === selectedCountry,
  );
  function fitUniversities() {
    if (universities.length)
      map.fitBounds(L.latLngBounds(universities.map((p) => [p.lat, p.lon])), {
        padding: [55, 65],
        maxZoom: 11,
        animate: false,
      });
    else if (selectedFeature)
      map.fitBounds(focusBounds(selectedFeature), {
        padding: [35, 60],
        maxZoom: 9,
        animate: false,
      });
  }
  useEffect(() => {
    if (!focusRequest) return;
    const feature = borders?.features.find(
      (row) => row.properties.iso_a2 === focusRequest.country,
    );
    if (feature)
      map.fitBounds(focusBounds(feature), {
        padding: [35, 70],
        maxZoom: 9,
        animate: false,
      });
    else if (!focusRequest.country)
      map.setView([25, 10], 2, { animate: false });
  }, [focusRequest, borders, map]);
  useEffect(() => {
    const observer = new ResizeObserver(() => map.invalidateSize());
    observer.observe(map.getContainer());
    return () => observer.disconnect();
  }, [map]);
  return (
    <>
      {!selectedCountry &&
        summaries.map((row) => {
          const position = tagPositions.get(row.country);
          if (!position) return null;
          const label =
            countryName(row.country) +
            ": " +
            number(row.listing_count) +
            " إعلان";
          return (
            <Marker
              key={row.country}
              position={position}
              title={label}
              alt={label}
              riseOnHover
              icon={L.divIcon({
                className: "scholar-marker country-tag",
                html:
                  '<span class="pin" data-country-tag="' +
                  row.country +
                  '"><b>' +
                  number(row.listing_count) +
                  "</b><small>" +
                  row.country +
                  "</small></span>",
                iconSize: [62, 35],
                iconAnchor: [31, 39],
              })}
              eventHandlers={{ click: () => onCountry(row.country) }}
            >
              <Tooltip direction="top" className="country-tooltip">
                {label}
              </Tooltip>
            </Marker>
          );
        })}
      {selectedFeature && (
        <GeoJSON
          key={selectedCountry}
          data={selectedFeature}
          style={{
            color: "#793de0",
            weight: 3.5,
            fill: false,
            className: "country-boundary country-selected",
            interactive: false,
          }}
          onEachFeature={(_, layer) =>
            layer.on("add", () => {
              (layer as L.Path)
                .getElement()
                ?.setAttribute("data-country", selectedCountry);
            })
          }
        />
      )}
      {selectedCountry && (
        <UniversityMarkers
          groups={universities}
          hoveredId={hoveredId}
          selectedPlacement={selectedPlacement}
          onSelect={onSelect}
        />
      )}
      <div className="country-map-toolbar" dir="rtl">
        {selectedCountry ? (
          <>
            <button
              className="floating-button"
              onClick={onWorld}
              aria-label="كل الدول"
              title="عرض خريطة العالم"
            >
              <Globe2 size={17} />
              <span>كل الدول</span>
            </button>
            <div className="country-map-heading">
              <strong>{countryName(selectedCountry)}</strong>
              <span>
                {number(selected?.listing_count || 0)} إعلان ·{" "}
                {number(universities.length)} موقع جامعة أو جهة بحثية
              </span>
            </div>
            <button
              className="floating-button"
              onClick={fitUniversities}
              aria-label="إظهار الجامعات"
              title="إظهار الجامعات"
            >
              <LocateFixed size={17} />
              <span>إظهار الجامعات</span>
            </button>
          </>
        ) : (
          <>
            <button
              className="floating-button"
              onClick={onWorld}
              aria-label="عرض خريطة العالم"
            >
              <Globe2 size={17} />
            </button>
            <div className="country-map-heading">
              <strong>استكشف {number(summaries.length)} وجهة</strong>
              <span>اختر دولة من الخريطة · قرّب لإظهار الوسوم المتقاربة</span>
            </div>
          </>
        )}
      </div>
      {selectedCountry && (
        <div className="country-location-note" dir="rtl">
          <GraduationCap size={18} />
          {universities.length ? (
            <span>
              تظهر المواقع المعروفة فقط.{" "}
              {number(selected?.unlocated_count || 0)} إعلان لا يحدد جامعة
              بعينها؛ يظل متاحًا في القائمة.
            </span>
          ) : (
            <span>
              لا يتوفر موقع جامعة موثوق لهذه الاختيارات بعد. يمكنك تصفح فرص{" "}
              {countryName(selectedCountry)} في القائمة.
            </span>
          )}
        </div>
      )}
    </>
  );
}
