"use strict";
const test = require("node:test");
const assert = require("node:assert/strict");
const {haversine, segmentFeatures, validPoint, analyze, dayRange, timelineFeaturesForDay} = require("./debugger.js");

function fix(id, ms, latitude, longitude, extra={}) {
  return {
    rawId:id, fixTime:ms, receivedAt:ms, latitude, longitude,
    accuracy:10, speed:1, speedAccuracy:0.5, adopted:true,
    ...extra
  };
}
test("zero coordinates are valid and malformed coordinates are not", () => {
  assert.equal(validPoint(fix(1,0,0,0)),true);
  assert.equal(validPoint({latitude:NaN,longitude:139}),false);
  assert.equal(validPoint({latitude:95,longitude:139}),false);
});
test("distance is zero at identical coordinates, positive for movement", () => {
  assert.equal(haversine(fix(1,0,35,139),fix(2,1000,35,139)),0);
  assert.ok(haversine(fix(1,0,35,139),fix(2,1000,35.001,139))>110);
});
test("straight walking points are not flagged", () => {
  const rows=[fix(1,1000,35,139),fix(2,6000,35.00003,139),fix(3,11000,35.00006,139)];
  const result=analyze(rows);
  assert.equal(result.findings.length,0);
  assert.ok(rows[1].calculatedSpeed>0);
});
test("out-and-back jump is flagged, even when <100m/s", () => {
  const rows=[fix(1,1000,35,139),fix(2,6000,35.002,139),fix(3,11000,35.00001,139)];
  const result=analyze(rows);
  assert.ok(rows[1].findings.includes("往復スパイク疑い"));
  assert.ok(rows[1].findings.includes("GPS速度と座標差が不一致"));
  assert.ok(rows[1].calculatedSpeed<100);
  assert.ok(result.byId.has(2));
});
test("a 2-minute measurement gap is diagnostic, not a rejection", () => {
  const rows=[fix(1,1000,35,139),fix(2,181001,35.001,139,{adopted:false,rejectReason:"WARP"})];
  const result=analyze(rows);
  assert.ok(result.findings.some(f=>f.kind==="測位間隔2分超"));
  assert.equal(rows[1].adopted,false);
});
test("lines break at gaps instead of pretending a straight route", () => {
  const rows=[fix(1,1000,35,139),fix(2,6000,35.0001,139),fix(3,200000,35.001,139),fix(4,205000,35.0011,139)];
  const features=segmentFeatures(rows,120000);
  assert.equal(features.length,2);
  assert.deepEqual(features.map(f=>f.geometry.coordinates.length),[2,2]);
});
test("JSON timeline produces separate trip routes in the selected time range", () => {
  const data={app:"Trode",timeline:[
    {type:"trip",mode:"WALKING",points:[
      {time:"2026-10-30T01:00:00Z",latitude:35,longitude:139},
      {time:"2026-10-30T01:00:05Z",latitude:35.001,longitude:139.001}
    ]},
    {type:"visit",latitude:35,longitude:139},
    {type:"trip",mode:"VEHICLE",points:[
      {time:"2026-10-29T01:00:00Z",latitude:35,longitude:139},
      {time:"2026-10-29T01:00:05Z",latitude:35.001,longitude:139.001}
    ]}
  ]};
  const features=timelineFeaturesForDay(data,Date.parse("2026-10-30T00:00:00Z"),Date.parse("2026-10-31T00:00:00Z"));
  assert.equal(features.length,1);
  assert.equal(features[0].properties.mode,"WALKING");
  assert.equal(features[0].geometry.coordinates.length,2);
});
test("local day range is positive and within 23-25h (DST)",()=>{
  const [start,end]=dayRange("2026-10-30");
  assert.ok(end>start);
  assert.ok(end-start>=23*3600*1000);
  assert.ok(end-start<=25*3600*1000);
});
