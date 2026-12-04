// Initial reference area. Only a foreground location fix creates a marker.
const map = L.map('map', {zoomControl:false, attributionControl:false})
  .setView([-23.19,-45.886], 13);
L.control.zoom({position:'topright',zoomInTitle:'Ampliar',zoomOutTitle:'Reduzir'}).addTo(map);
L.control.attribution({prefix:false}).addTo(map);
const tiles = L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png',{
  maxZoom:19, updateWhenIdle:true, keepBuffer:1,
  attribution:'© <a href="https://www.openstreetmap.org/copyright">OpenStreetMap contributors</a>'
});
const failure = document.getElementById('failure');
let failed = false;
tiles.on('loading', () => { failed=false; });
tiles.on('tileerror', () => { failed=true; failure.hidden=false; });
tiles.on('load', () => { failure.hidden=!failed; });
tiles.addTo(map);
document.getElementById('retry').onclick = () => tiles.redraw();
let marker;
window.showFix = (lat,lon,approximate) => {
  if (!Number.isFinite(lat) || !Number.isFinite(lon) || Math.abs(lat)>90 || Math.abs(lon)>180) return;
  if (marker) marker.remove();
  marker = L.circleMarker([lat,lon],{radius:8,color:'#fff',weight:3,fillColor:'#1854df',fillOpacity:1})
    .bindTooltip(approximate?'Posição aproximada':'Posição obtida').addTo(map);
  map.setView([lat,lon],approximate?13:16);
};
