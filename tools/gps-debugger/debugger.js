/* Trode GPS Debugger
 * Read-only SQLite analysis: the file stays in browser memory. No uploads.
 * External requests are limited to JS/WASM assets and background map tiles.
 */
"use strict";

const MAX_DB_BYTES = 256 * 1024 * 1024;
const MAX_JSON_BYTES = 128 * 1024 * 1024;
const MAX_DAY_POINTS = 30000;
const MAX_TABLE_ROWS = 600;
const GAP_MS = 2 * 60 * 1000;
const MAP_STYLE = "https://tiles.openfreemap.org/styles/liberty";

const $ = (id) => document.getElementById(id);
const state = {
  db: null, sql: null, minTime: null, maxTime: null,
  all: [], candidateIds: new Set(), timeline: null, timelineFeatures: [],
  selected: null, map: null, mapReady: false, loading: false
};
const emptyFC = () => ({type:"FeatureCollection", features:[]});
const finite = (n) => n !== null && n !== undefined && Number.isFinite(Number(n));
const num = (n) => finite(n) ? Number(n) : null;
const validPoint = (p) => finite(p.latitude) && finite(p.longitude) &&
    Number(p.latitude) >= -85 && Number(p.latitude) <= 85 &&
    Number(p.longitude) >= -180 && Number(p.longitude) <= 180;
const fmt = (n, digits=1) => finite(n) ? Number(n).toFixed(digits) : "—";
const clock = (ms) => new Date(Number(ms)).toLocaleTimeString("ja-JP", {hour12:false});
const timestamp = (ms) => finite(ms) ? new Date(Number(ms)).toLocaleString("ja-JP", {hour12:false}) : "—";

function setStatus(message, isError=false) {
  $("status").textContent = message;
  $("status").classList.toggle("error", isError);
}
function localDayKey(ms) {
  const d = new Date(ms);
  return [d.getFullYear(), String(d.getMonth()+1).padStart(2,"0"), String(d.getDate()).padStart(2,"0")].join("-");
}
function dayRange(key) {
  const values = key.split("-").map(Number);
  if (values.length !== 3 || !values.every(Number.isInteger)) throw new Error("日付が無効です");
  const start = new Date(values[0], values[1]-1, values[2]).getTime();
  const end = new Date(values[0], values[1]-1, values[2]+1).getTime();
  if (!Number.isFinite(start) || !Number.isFinite(end)) throw new Error("日付が無効です");
  return [start, end];
}
function haversine(a,b) {
  const lat1 = Number(a.latitude)*Math.PI/180, lat2 = Number(b.latitude)*Math.PI/180;
  const dlat=lat2-lat1, dlon=(Number(b.longitude)-Number(a.longitude))*Math.PI/180;
  const h=Math.sin(dlat/2)**2+Math.cos(lat1)*Math.cos(lat2)*Math.sin(dlon/2)**2;
  return 12742000 * Math.asin(Math.sqrt(Math.min(1,h)));
}
function segmentFeatures(points, gapMs, props={}) {
  const features = [];
  let section = [];
  function flush() {
    if (section.length > 1) {
      features.push({type:"Feature",properties:props,geometry:{type:"LineString",coordinates:section}});
    }
    section = [];
  }
  let last = null;
  for (const p of points) {
    if (!validPoint(p)) { flush(); last=null; continue; }
    if (last && (p.fixTime-last.fixTime > gapMs || p.fixTime <= last.fixTime)) flush();
    section.push([Number(p.longitude), Number(p.latitude)]);
    last = p;
  }
  flush();
  return features;
}
function pointFeatures(points) {
  return points.filter(validPoint).map(p => ({
    type:"Feature",
    properties:{ rawId:p.rawId, adopted:p.adopted ? 1 : 0, suspect: state.candidateIds.has(p.rawId) ? 1 : 0 },
    geometry:{ type:"Point",coordinates:[p.longitude,p.latitude] }
  }));
}
function analyze(rows) {
  state.candidateIds = new Set();
  const byId = new Map();
  const findings = [];
  for (let i=0;i<rows.length;i++) {
    const p=rows[i], prev=rows[i-1], next=rows[i+1];
    p.findings=[];
    p.calculatedSpeed=null;
    p.distanceFromPrev=null;
    if (prev) {
      const dt=p.fixTime-prev.fixTime;
      if (dt>0) {
        p.distanceFromPrev=haversine(prev,p);
        p.calculatedSpeed=p.distanceFromPrev/(dt/1000);
        if (dt>GAP_MS) p.findings.push("測位間隔2分超");
      } else p.findings.push("時刻重複・逆転");
    }
    if (finite(p.receivedAt) && p.receivedAt-p.fixTime>120000) p.findings.push("受信遅延2分超");
    // A returning spike can have entirely plausible one-way speed. Examine both neighbors.
    if (prev && next && prev.fixTime<p.fixTime && p.fixTime<next.fixTime &&
        p.fixTime-prev.fixTime<=120000 && next.fixTime-p.fixTime<=120000) {
      const d1=haversine(prev,p), d2=haversine(p,next), d3=haversine(prev,next);
      const v1=d1/((p.fixTime-prev.fixTime)/1000);
      const v2=d2/((next.fixTime-p.fixTime)/1000);
      if (d1>=70 && d2>=70 && v1>8 && v2>8 && d3<Math.max(40,(d1+d2)*0.30)) {
        p.findings.push("往復スパイク疑い");
      }
    }
    // A speed disagreement is diagnostic only: Fused speed and position fixes may differ.
    if (p.calculatedSpeed!==null && prev && p.fixTime-prev.fixTime<=60000 &&
        p.calculatedSpeed>12 && finite(p.speed) && p.speed<Math.max(3,p.calculatedSpeed*0.2) &&
        finite(p.accuracy) && p.accuracy<=40) {
      p.findings.push("GPS速度と座標差が不一致");
    }
    if (p.findings.length) {
      state.candidateIds.add(p.rawId);
      for (const kind of p.findings) findings.push({id:p.rawId,time:p.fixTime,kind});
    }
    byId.set(p.rawId,p);
  }
  return {byId,findings};
}
let indexed = {byId:new Map(),findings:[]};

async function loadDb(file) {
  if (!file) return;
  if (file.size>MAX_DB_BYTES) throw new Error("DBが256MBを超えています。期間を絞ったコピーを用意してください。");
  if (typeof initSqlJs !== "function") throw new Error("sql.jsの読み込みに失敗しました。ネットワーク接続を確認してください。");
  setStatus("SQLiteを読み込んでいます…");
  if (!state.sql) state.sql=await initSqlJs({
    locateFile: name => "https://cdn.jsdelivr.net/npm/sql.js@1.13.0/dist/" + name
  });
  const bytes = new Uint8Array(await file.arrayBuffer());
  const candidateDb = new state.sql.Database(bytes);
  try {
    const cols = candidateDb.exec("PRAGMA table_info(raw_locations)");
    if (!cols.length || !cols[0].values.length) throw new Error("raw_locationsテーブルがありません。Trodeのデータベースを選択してください。");
    const fields = new Set(cols[0].values.map(row=>row[1]));
    const required = ["rawId","fixTime","latitude","longitude","shouldSave"];
    const absent = required.filter(name=>!fields.has(name));
    if (absent.length) throw new Error("必要なカラムがありません: " + absent.join(", "));
    const [minTime,maxTime] = candidateDb.exec(
      "SELECT MIN(fixTime), MAX(fixTime) FROM raw_locations"
    )[0]?.values[0] || [null,null];
    if (!finite(minTime) || !finite(maxTime)) throw new Error("GPS記録がありません。");
    if (state.db) state.db.close();
    state.db=candidateDb;
    state.minTime=Number(minTime); state.maxTime=Number(maxTime);
    const selected=$("day"), min=localDayKey(state.minTime), max=localDayKey(state.maxTime);
    selected.min=min; selected.max=max; selected.value=max; selected.disabled=false;
    $("prevDay").disabled=false; $("nextDay").disabled=false; $("fitMap").disabled=false;
    await loadDay();
  } catch(e) {
    if (state.db !== candidateDb) candidateDb.close();
    throw e;
  }
}
function queryDay(start,end) {
  const sql = "SELECT rawId,fixTime,latitude,longitude,accuracy,speed,speedAccuracy,provider,shouldSave,rejectReason,issuesJson,receivedAt,savedAt FROM raw_locations WHERE fixTime>=? AND fixTime<? ORDER BY fixTime,rawId LIMIT ?";
  const stmt=state.db.prepare(sql);
  const rows=[];
  try {
    stmt.bind([start,end,MAX_DAY_POINTS+1]);
    while(stmt.step()) {
      const o=stmt.getAsObject();
      if (!validPoint(o)) continue;
      rows.push({
        rawId:Number(o.rawId),fixTime:Number(o.fixTime),
        latitude:Number(o.latitude),longitude:Number(o.longitude),
        accuracy:num(o.accuracy),speed:num(o.speed),speedAccuracy:num(o.speedAccuracy),
        provider:String(o.provider??""),adopted:Number(o.shouldSave)===1,
        rejectReason:o.rejectReason,issuesJson:o.issuesJson,
        receivedAt:num(o.receivedAt),savedAt:num(o.savedAt)
      });
    }
  } finally { stmt.free(); }
  return {rows:rows.slice(0,MAX_DAY_POINTS),limited:rows.length>MAX_DAY_POINTS};
}
function timelineFeaturesForDay(data,start,end) {
  const features=[];
  if (!data || !Array.isArray(data.timeline)) return features;
  for (const item of data.timeline) {
    if (item.type!=="trip" || !Array.isArray(item.points)) continue;
    const points=item.points
      .filter(p => p && validPoint(p) && Number.isFinite(Date.parse(p.time)))
      .map(p => ({latitude:Number(p.latitude),longitude:Number(p.longitude),fixTime:Date.parse(p.time)}))
      .filter(p => p.fixTime>=start && p.fixTime<end)
      .sort((a,b)=>a.fixTime-b.fixTime);
    if (points.length<2) continue;
    features.push(...segmentFeatures(points,4*60*1000,{mode:String(item.mode||"")}));
  }
  return features;
}
function parseTimeline() {
  if (!state.timeline || !$("day").value) return [];
  const [start,end]=dayRange($("day").value);
  return timelineFeaturesForDay(state.timeline,start,end);
}
async function loadDay() {
  if (!state.db || !$("day").value) return;
  const [start,end]=dayRange($("day").value);
  const {rows,limited}=queryDay(start,end);
  state.all=rows;
  state.selected=null;
  indexed=analyze(rows);
  state.timelineFeatures=parseTimeline();
  renderAll();
  const msg=rows.length.toLocaleString("ja-JP")+"点を読み込みました（"+$("day").value+"）。" +
    (limited ? " この日の最初の30,000点のみ表示しています。DBを分割して調査してください。" : "") +
    (state.timeline ? " タイムラインJSONも重ねています。" : "");
  setStatus(msg);
}
async function loadJson(file) {
  if (!file) return;
  if (file.size>MAX_JSON_BYTES) throw new Error("JSONが128MBを超えています。短い期間で再エクスポートしてください。");
  const data=JSON.parse(await file.text());
  if (!data || data.app!=="Trode" || !Array.isArray(data.timeline))
    throw new Error("TrodeのタイムラインJSONではありません。");
  state.timeline=data;
  state.timelineFeatures=state.db ? parseTimeline() : [];
  $("countTimeline").textContent=state.timelineFeatures.length.toLocaleString("ja-JP");
  renderMap();
  setStatus("タイムラインJSONを読み込みました。SQLiteと同じ期間の経路を表示します。");
}
function setMetric(id,n) { $(id).textContent=Number(n).toLocaleString("ja-JP"); }
function renderAll() {
  const all=state.all;
  setMetric("countAll",all.length);
  setMetric("countAdopted",all.filter(p=>p.adopted).length);
  setMetric("countRejected",all.filter(p=>!p.adopted).length);
  setMetric("countSuspect",state.candidateIds.size);
  setMetric("countGap",all.filter(p=>p.findings.includes("測位間隔2分超")).length);
  setMetric("countTimeline",state.timelineFeatures.length);
  $("pointInfo").textContent="地図の点、または下の表の行を選択してください。";
  renderCandidates(); renderTable(); renderChart(); renderMap();
}
function renderCandidates() {
  const list=$("candidateList");
  list.replaceChildren();
  if (!indexed.findings.length) {
    const li=document.createElement("li");
    li.className="empty";
    li.textContent="自動検出した候補はありません（正常と断定するものではありません）。";
    list.append(li);
    return;
  }
  for (const f of indexed.findings.slice(0,200)) {
    const li=document.createElement("li"), b=document.createElement("button"), small=document.createElement("small");
    b.type="button"; b.textContent=clock(f.time)+" — "+f.kind;
    small.textContent="rawId #"+f.id;
    b.append(small); b.addEventListener("click",()=>selectPoint(f.id));
    li.append(b);list.append(li);
  }
  if (indexed.findings.length>200) {
    const li=document.createElement("li");li.className="empty";
    li.textContent="候補の先頭200件を表示中"; list.append(li);
  }
}
function renderTable() {
  const tbody=$("pointRows"); tbody.replaceChildren();
  const all=state.all;
  for (const p of all.slice(0,MAX_TABLE_ROWS)) {
    const tr=document.createElement("tr");tr.dataset.id=String(p.rawId);
    const cells=[clock(p.fixTime),fmt(p.accuracy),fmt(p.speed!==null?p.speed*3.6:null),
      fmt(p.calculatedSpeed!==null?p.calculatedSpeed*3.6:null),
      p.adopted?"採用":String(p.rejectReason||"不採用"),p.findings.join(" / ")||"—"];
    for (const cell of cells) {
      const td=document.createElement("td");td.textContent=cell;tr.append(td);
    }
    if (!p.adopted || p.findings.length) tr.classList.add("red");
    tr.addEventListener("click",()=>selectPoint(p.rawId));
    tbody.append(tr);
  }
  if (all.length>MAX_TABLE_ROWS) {
    const tr=document.createElement("tr"),td=document.createElement("td");
    td.colSpan=6;td.textContent="表は先頭"+MAX_TABLE_ROWS+"件のみ表示（地図・統計・グラフは最大"+MAX_DAY_POINTS+"件）。";
    tr.append(td);tbody.append(tr);
  }
  if (!all.length) {
    const tr=document.createElement("tr"),td=document.createElement("td");
    td.colSpan=6;td.textContent="指定日にGPS記録はありません。";tr.append(td);tbody.append(tr);
  }
}
function svgNode(name,attrs={},textValue=null) {
  const el=document.createElementNS("http://www.w3.org/2000/svg",name);
  for (const [k,v] of Object.entries(attrs)) el.setAttribute(k,String(v));
  if (textValue!==null) el.textContent=textValue;
  return el;
}
function renderChart() {
  const svg=$("chart");svg.replaceChildren();svg.setAttribute("viewBox","0 0 760 230");
  const data=state.all;
  if (data.length<2) {
    svg.append(svgNode("text",{x:18,y:38,fill:"#536477"},"比較するGPS点がありません。")); return;
  }
  const l=55,t=15,w=685,h=170;
  const x=p=>l + w*(p.fixTime-data[0].fixTime)/Math.max(1,data[data.length-1].fixTime-data[0].fixTime);
  const speedKm=p=>p.calculatedSpeed!==null?p.calculatedSpeed*3.6:null;
  const y=s=>t+h-h*Math.min(180,Math.max(0,s))/180;
  for (let i=0;i<=3;i++) {
    const v=i*60,yy=y(v);
    svg.append(svgNode("line",{x1:l,y1:yy,x2:l+w,y2:yy,stroke:"#e0e6ee"}));
    svg.append(svgNode("text",{x:8,y:yy+4,fill:"#536477","font-size":12},v+" km/h"));
  }
  const sampleStep=Math.max(1,Math.ceil(data.length/3000));
  for (const [color,getValue] of [
    ["#2563eb",p=>p.speed!==null?p.speed*3.6:null],
    ["#d97706",speedKm]
  ]) {
    let d="",connected=false,last=null;
    for (let i=0;i<data.length;i+=sampleStep) {
      const p=data[i],value=getValue(p);
      const gap=last && p.fixTime-last.fixTime>GAP_MS;
      if (value===null || !Number.isFinite(value)) {connected=false;last=null;continue;}
      d+=(connected&&!gap?"L":"M")+x(p).toFixed(2)+","+y(value).toFixed(2)+" ";
      connected=true;last=p;
    }
    svg.append(svgNode("path",{d,stroke:color,"stroke-width":1.7,fill:"none"}));
  }
  svg.append(svgNode("text",{x:l,y:214,fill:"#536477","font-size":12},clock(data[0].fixTime)));
  svg.append(svgNode("text",{x:l+w-70,y:214,fill:"#536477","font-size":12},clock(data[data.length-1].fixTime)));
  svg.append(svgNode("text",{x:245,y:214,fill:"#2563eb","font-size":12},"— GPS速度"));
  svg.append(svgNode("text",{x:365,y:214,fill:"#d97706","font-size":12},"— 座標差の速度"));
  const hit=svgNode("rect",{x:l,y:t,width:w,height:h,fill:"transparent"});
  hit.addEventListener("click",event=>{
    const rect=svg.getBoundingClientRect();
    const fraction=(event.clientX-rect.left)/rect.width;
    const target=data[0].fixTime+Math.min(1,Math.max(0,(fraction*760-l)/w))*(data[data.length-1].fixTime-data[0].fixTime);
    let lo=0,hi=data.length-1;
    while(lo<hi) {const mid=(lo+hi)>>1;if(data[mid].fixTime<target)lo=mid+1;else hi=mid;}
    const i=(lo>0 && Math.abs(data[lo-1].fixTime-target)<Math.abs(data[lo].fixTime-target))?lo-1:lo;
    selectPoint(data[i].rawId);
  });
  hit.style.cursor="crosshair";svg.append(hit);
}
function showPointInfo(p) {
  const lines=[
    "rawId: "+p.rawId,
    "測位: "+timestamp(p.fixTime),
    "受信: "+timestamp(p.receivedAt),
    "保存: "+timestamp(p.savedAt),
    "座標: "+p.latitude.toFixed(7)+", "+p.longitude.toFixed(7),
    "水平精度: "+fmt(p.accuracy)+" m / プロバイダ: "+p.provider,
    "GPS速度: "+fmt(p.speed!==null?p.speed*3.6:null)+" km/h",
    "速度精度: "+fmt(p.speedAccuracy)+" m/s",
    "前点からの距離: "+fmt(p.distanceFromPrev)+" m",
    "座標差からの速度: "+fmt(p.calculatedSpeed!==null?p.calculatedSpeed*3.6:null)+" km/h",
    "保存時フィルタ: "+(p.adopted?"採用":"不採用 ("+(p.rejectReason||"理由不明")+")"),
    "診断候補: "+(p.findings.join(" / ")||"なし"),
    "保存時のissuesJson: "+(p.issuesJson||"なし")
  ];
  $("pointInfo").textContent=lines.join("\n");
}
function selectPoint(id) {
  const p=indexed.byId.get(Number(id));
  if (!p)return;
  state.selected=p.rawId;
  showPointInfo(p);
  for (const row of $("pointRows").querySelectorAll("tr[data-id]"))
    row.classList.toggle("active",row.dataset.id===String(id));
  if (state.mapReady) {
    updateSource("selected-point",{type:"FeatureCollection",features:[{
      type:"Feature",properties:{},geometry:{type:"Point",coordinates:[p.longitude,p.latitude]}
    }]});
    state.map.easeTo({center:[p.longitude,p.latitude],zoom:Math.max(state.map.getZoom(),14),duration:400});
  }
}
function makeFC(features) {return {type:"FeatureCollection",features};}
function updateSource(id,fc) {
  const src=state.map.getSource(id);
  if (src)src.setData(fc);
}
function setVisibility(id,visible) {
  if (state.map.getLayer(id))state.map.setLayoutProperty(id,"visibility",visible?"visible":"none");
}
function initMap() {
  if (!window.maplibregl) {
    $("mapStatus").textContent="MapLibre GL JSが読み込めません。ネットワーク接続を確認してください。";return;
  }
  try {
    state.map=new maplibregl.Map({container:"map",style:MAP_STYLE,center:[139.767,35.681],zoom:11,attributionControl:true});
    state.map.addControl(new maplibregl.NavigationControl({showCompass:false}),"top-right");
    state.map.on("load",()=>{
      state.mapReady=true;
      for (const id of ["raw-path","adopted-path","timeline-path","raw-points","selected-point"])
        state.map.addSource(id,{type:"geojson",data:emptyFC()});
      state.map.addLayer({id:"raw-line",type:"line",source:"raw-path",paint:{"line-color":"#d97706","line-width":2,"line-dasharray":[3,2],"line-opacity":0.85}});
      state.map.addLayer({id:"adopted-line",type:"line",source:"adopted-path",paint:{"line-color":"#2563eb","line-width":3,"line-opacity":0.9}});
      state.map.addLayer({id:"timeline-line",type:"line",source:"timeline-path",paint:{"line-color":"#7c3aed","line-width":4,"line-opacity":0.9}});
      state.map.addLayer({id:"raw-dots",type:"circle",source:"raw-points",paint:{
        "circle-color":["case",["==",["get","adopted"],1],"#d97706","#dc2626"],
        "circle-radius":["case",["==",["get","adopted"],1],3,5],
        "circle-stroke-color":"#ffffff","circle-stroke-width":0.7,"circle-opacity":0.9
      }});
      state.map.addLayer({id:"selected-halo",type:"circle",source:"selected-point",paint:{"circle-color":"#ffffff","circle-radius":10,"circle-stroke-width":3,"circle-stroke-color":"#111827"}});
      state.map.on("click","raw-dots",event=>{
        const feature=event.features?.[0];
        if (feature)selectPoint(feature.properties.rawId);
      });
      state.map.on("mouseenter","raw-dots",()=>{state.map.getCanvas().style.cursor="pointer";});
      state.map.on("mouseleave","raw-dots",()=>{state.map.getCanvas().style.cursor="";});
      renderMap(); fitMap();
    });
    state.map.on("error",e=>{$("mapStatus").textContent="地図タイルの取得に失敗しました。背景地図が表示されなくても表・速度グラフは利用できます。";console.warn("map error",e.error);});
  } catch(e) {
    $("mapStatus").textContent="地図を初期化できませんでした: "+e.message;
  }
}
function renderMap() {
  if (!state.mapReady)return;
  const all=state.all;
  updateSource("raw-path",makeFC(segmentFeatures(all,GAP_MS)));
  updateSource("adopted-path",makeFC(segmentFeatures(all.filter(p=>p.adopted),GAP_MS)));
  updateSource("timeline-path",makeFC(state.timelineFeatures));
  updateSource("raw-points",makeFC(pointFeatures(all)));
  const p=indexed.byId.get(state.selected);
  updateSource("selected-point",p?makeFC([{type:"Feature",properties:{},geometry:{type:"Point",coordinates:[p.longitude,p.latitude]}}]):emptyFC());
  setVisibility("raw-line",$("showRaw").checked);
  setVisibility("raw-dots",$("showRaw").checked);
  setVisibility("adopted-line",$("showAdopted").checked);
  setVisibility("timeline-line",$("showTimeline").checked);
}
function fitMap() {
  if (!state.mapReady)return;
  const coords=[];
  if ($("showAdopted").checked) for (const p of state.all)if (p.adopted)coords.push([p.longitude,p.latitude]);
  if (!coords.length && $("showRaw").checked)for (const p of state.all)coords.push([p.longitude,p.latitude]);
  if ($("showTimeline").checked)for (const f of state.timelineFeatures)coords.push(...f.geometry.coordinates);
  if (!coords.length)return;
  const bounds=new maplibregl.LngLatBounds(coords[0],coords[0]);
  for (const coord of coords)bounds.extend(coord);
  state.map.fitBounds(bounds,{padding:48,maxZoom:16,duration:400});
}
function shiftDay(days) {
  const v=$("day").value;
  if (!v)return;
  const [y,m,d]=v.split("-").map(Number);
  const next=localDayKey(new Date(y,m-1,d+days).getTime());
  if (next<$("day").min || next>$("day").max)return;
  $("day").value=next;loadDay().then(fitMap).catch(e=>setStatus(e.message,true));
}
function setup() {
  initMap();
  $("dbFile").addEventListener("change",async e=>{
    try { await loadDb(e.target.files[0]);fitMap(); } catch(err){setStatus("SQLite読込エラー: "+err.message,true);}
  });
  $("jsonFile").addEventListener("change",async e=>{
    try {await loadJson(e.target.files[0]);}catch(err){setStatus("JSON読込エラー: "+err.message,true);}
  });
  $("day").addEventListener("change",()=>loadDay().then(fitMap).catch(e=>setStatus(e.message,true)));
  $("prevDay").addEventListener("click",()=>shiftDay(-1));
  $("nextDay").addEventListener("click",()=>shiftDay(1));
  $("fitMap").addEventListener("click",fitMap);
  for (const id of ["showRaw","showAdopted","showTimeline"])
    $(id).addEventListener("change",renderMap);
}
if (typeof document !== "undefined") setup();
if (typeof module !== "undefined" && module.exports) {
  module.exports = { haversine, segmentFeatures, validPoint, analyze, dayRange, localDayKey, timelineFeaturesForDay };
}
