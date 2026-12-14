import { useEffect, useRef } from "react";
import L from "leaflet";
import { MarkerClusterGroup } from "leaflet.markercluster";
import { useMap } from "react-leaflet";
import type { MapGroup } from "../types";
import { number } from "../labels";

export function UniversityMarkers({
  groups,
  hoveredId,
  selectedPlacement,
  onSelect,
}: {
  groups: MapGroup[];
  hoveredId: string | null;
  selectedPlacement: string;
  onSelect: (group: MapGroup) => void;
}) {
  const map = useMap();
  const selection = useRef(onSelect);
  selection.current = onSelect;
  const markers = useRef<Map<string, { marker: L.Marker; group: MapGroup }>>(
    new Map(),
  );
  const key = JSON.stringify(groups);
  useEffect(() => {
    const rows = JSON.parse(key) as MapGroup[];
    const cluster = new MarkerClusterGroup({
      maxClusterRadius: 65,
      showCoverageOnHover: false,
      animate: false,
      spiderfyOnMaxZoom: true,
      spiderfyDistanceMultiplier: 1.6,
      clusterLabel: (c) =>
        number(c.getChildCount()) + " مواقع جامعات، اضغط للتقريب",
      iconCreateFunction: (c) =>
        L.divIcon({
          className: "scholar-marker university-cluster",
          html:
            '<span class="campus-cluster-badge"><b>' +
            c.getChildCount() +
            "</b><span>مواقع</span></span>",
          iconSize: [68, 40],
          iconAnchor: [34, 20],
        }),
    });
    const next = new Map<string, { marker: L.Marker; group: MapGroup }>();
    for (const group of rows) {
      const icon = L.divIcon({
        className: "scholar-marker university-pin",
        html:
          '<span class="pin"><span aria-hidden="true">⌂</span><b>' +
          group.scholarship_ids.length +
          "</b></span>",
        iconSize: [58, 37],
        iconAnchor: [29, 42],
        popupAnchor: [0, -38],
      });
      const marker = L.marker([group.lat, group.lon], {
        icon,
        title: group.name,
        bubblingMouseEvents: false,
      });
      const popup = document.createElement("div");
      popup.className = "map-popup";
      popup.dir = "rtl";
      const title = document.createElement("strong");
      title.dir = "auto";
      title.textContent = group.name;
      popup.appendChild(title);
      const precision = document.createElement("p");
      precision.textContent =
        number(group.scholarship_ids.length) +
        " إعلان · " +
        (group.precision === "campus" ? "موقع الحرم" : "موقع مدينة تقريبي");
      popup.appendChild(precision);
      const button = document.createElement("button");
      button.className = "text-button";
      button.textContent = "عرض منح هذه الجامعة";
      button.onclick = () => selection.current(group);
      popup.appendChild(button);
      marker.bindPopup(popup, { autoPan: false });
      marker.on("click", () => selection.current(group));
      cluster.addLayer(marker);
      next.set(group.key, { marker, group });
    }
    markers.current = next;
    // The plugin supports Leaflet1.9 at runtime; its2.x declarations use the
    // newer generic base-layer type. Keep that interoperability cast local.
    const layer = cluster as unknown as L.Layer;
    map.addLayer(layer);
    return () => {
      map.removeLayer(layer);
      markers.current.clear();
    };
  }, [map, key]);
  useEffect(() => {
    for (const { marker, group } of markers.current.values()) {
      const active =
        group.id === selectedPlacement ||
        (!!hoveredId && group.scholarship_ids.includes(hoveredId));
      marker.setZIndexOffset(active ? 2000 : 0);
      marker
        .getElement()
        ?.querySelector(".pin")
        ?.classList.toggle("pin-active", active);
    }
  }, [hoveredId, selectedPlacement, key]);
  return null;
}
