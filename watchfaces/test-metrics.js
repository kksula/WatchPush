const fs = require('fs'), vm = require('vm'), assert = require('assert'), path = require('path');
for(const name of ['1-cyan','2-lime','3-violet','4-pink']){
 const dir=path.join(__dirname,'projects',name,'src');
 const face=fs.readdirSync(dir).find(x=>/^watch[0-9]+$/.test(x));
 let script=fs.readFileSync(path.join(dir,face,'index.ux'),'utf8').split('<script>')[1].split('</script>')[0].replace(/^import .*$/gm,'').replace('export default {','result = {');
 const today=new Date(), at=(h,m,day=0)=>new Date(today.getFullYear(),today.getMonth(),today.getDate()+day,h,m).getTime();
 let weather={SUNRISE_TIME: at(6,3)/1000,SUNSET_TIME: String(at(17,16))};
 let separateP0=null;
 let savedRef=null;
 let subscriptions={},hcb,bcb,fail,healthStops=0,baroStops=0,intervals=new Set(),reads=0;
 const sandbox={result:null, Date, Math, isFinite, isNaN, JSON,
 event:{subscribe(o){subscriptions[o.eventName]=o.callback;return o.eventName},publish(){},unsubscribe(){}},
 health:{DATA_TYPES:{STEP_COUNT:1},STATISTIC_TYPES:{SUM:1}, getTodayStatistic(o){reads++;o.success({value:1234})},subscribeTodayStatistic(o){hcb=o.callback},unsubscribeTodayStatistic(){healthStops++}},
 sensor:{subscribeBarometer(o){bcb=o.callback;fail=o.fail},unsubscribeBarometer(){baroStops++}},
 storage:{getSync({key}){return key==='watchpush.altitude.reference.v1'?savedRef:key==='todayActivity.CURRENT_DATA'?{step_value:1000}:key==='weather.WEATHER_INFO_G'?weather:key==='weather.P0'?separateP0:null},set({key,value}){assert.equal(key,'watchpush.altitude.reference.v1');savedRef=value}},battery:{getStatusSync(){return {level:.83}}},
 setInterval(f){intervals.add(f);return f},clearInterval(f){intervals.delete(f)},setTimeout(){return 1},clearTimeout(){}
 };
 vm.runInNewContext(fs.readFileSync(path.join(dir,face,'almanac.js'),'utf8').replace(/^export /gm,''),sandbox);
 vm.runInNewContext(script,sandbox);
 const x=Object.assign({},sandbox.result.data,sandbox.result);
 x.onInit();
 assert.equal(x.steps,'1234');assert.equal(reads,1);assert.equal(x.sunriseText,'06:03');assert.equal(x.sunsetText,'17:16');
 weather={sunRise:at(7,5)/1000,sunSet:at(18,8)/1000};subscriptions['event.weather.UPDATE']();assert.equal(x.sunriseText,'07:05');assert.equal(x.sunsetText,'18:08');
 weather={SUNRISE_TIME:at(6,3,-1)/1000,SUNSET_TIME:at(17,16,-1)/1000};subscriptions['event.weather.UPDATE']();assert.equal(x.sunriseText,'--:--');assert.equal(x.sunsetText,'--:--');
 weather={SUNRISE_TIME:'06:03',SUNSET_TIME:-1};x.refreshWeather();assert.equal(x.sunriseText,'--:--');assert.equal(x.sunsetText,'--:--');
 weather=null;x.refreshWeather();assert.equal(x.sunriseText,'--:--');assert.equal(x.sunsetText,'--:--');
 hcb({value:1245});assert.equal(x.steps,'1245');x.applyActivity({step_value:1000});assert.equal(x.steps,'1245');
 assert.equal(x.normalizePressure(1000),100000);assert.equal(x.normalizePressure(100),100000);assert.equal(x.normalizePressure(100000),100000);assert.equal(x.normalizePressure(0),null);
 x._barometerStartedAt=Date.now()-4000;x.checkBarometer();assert.equal(x.altitude,'WAIT');
 bcb({pressure:1000});assert.equal(x.altitude,'111m*');
 // Synced sea-level pressure is used, not a fixed height offset.
 const expected=(p,p0)=>Math.round(44330*(1-Math.pow(p/p0,0.190294957)))+'m';
 weather={P0:1017.3};subscriptions['event.weather.UPDATE']();assert.equal(x.altitude,expected(100000,101730));assert.equal(x._seaLevelSource,'P0');
 weather={seaPressure:1018.5};x.refreshWeather();assert.equal(x.altitude,expected(100000,101850));
 weather={pressure:101800};x.refreshWeather();assert.equal(x.altitude,expected(100000,101800));
 weather={P0:-1,seaPressure:'invalid'};x.refreshWeather();assert.equal(x.altitude,'111m*');
 separateP0=101.73;x.refreshWeather();assert.equal(x.altitude,expected(100000,101730));
 separateP0=null;weather=null;x.refreshWeather();assert.equal(x.altitude,'111m*');
 // Exact native event; unknown cache key cannot erase it.
 subscriptions['event.altbar.GETP0']({package:'com.vivo.weather',params:'{"p0":1017.3}'});
 assert.equal(x.altitude,expected(100000,101730)); x.refreshWeather(); assert.equal(x.altitude,expected(100000,101730));
 subscriptions['event.altbar.GETP0']({package:'other.app',params:{p0:1020}});
 assert.equal(x.altitude,expected(100000,101730));
 subscriptions['event.altbar.GETP0']({package:'com.vivo.weather',params:{p0:0}});
 assert.equal(x.altitude,expected(100000,101730));
 subscriptions['event.weather.UPDATE']({package:'com.vivo.weather',params:{pressure:1020}});
 assert.equal(x.altitude,expected(100000,101730)); // ambiguous pressure on generic event ignored
 x._eventRef.at=Date.now()-86400001;x.refreshWeather();assert.equal(x.altitude,'111m*');
 // Manual calibration for an arbitrary test altitude, with an actual
 // pressure reference that responds to subsequent sensor changes.
 x.openCalibration();assert(x.calOpen);x.calHeight=240;x.saveCalibration();
 assert(!x.calOpen);assert.equal(x.altitude,'240mC');
 const ref=x._manualRef.pressure;
 assert(Math.abs(ref-100000/Math.pow(1-240/44330,1/.190294957))<.01);
 x._pressure=null;x._lastPressureAt=0;bcb({pressure:99900});
 assert.equal(x.altitude,expected(99900,ref)+'C');
 const stored=JSON.parse(savedRef);assert.equal(stored.manual.source,'manual');
 x._manualRef=null;x.restoreReferences();assert.equal(x._manualRef.pressure,ref);
 x._manualRef.at=Date.now()-86400001;x.refreshWeather();assert(/m\*$/.test(x.altitude));
 x.openCalibration();x._lastSensorAt=Date.now()-10001;x.calHeight=300;x.saveCalibration();assert(x.calOpen);
 x.closeCalibration();x._pressure=null;x._lastPressureAt=0;bcb({pressure:1000});
 x.openCalibration();x.calHeight=-25;x.saveCalibration();assert.equal(x.altitude,'-25mC');
 x._manualRef.at=Date.now()-1;subscriptions['event.altbar.GETP0']({package:'com.vivo.weather',params:{data:{P0:1017.3}}});
 assert.equal(x.altitude,expected(100000,101730)); 
 x._eventRef.at=Date.now()-86400001;x.resetCalibration();assert.equal(x.altitude,'111m*');
 assert.equal(x.normalizeSeaLevelPressure(true),null);assert.equal(x.normalizeSeaLevelPressure(500),null);assert.equal(x.normalizeSeaLevelPressure(101.73),101730);
 const former=hcb,formerBaro=bcb;
 x.onHide();assert.equal(healthStops,1);assert.equal(baroStops,1);assert.equal(intervals.size,0);
 former({value:9999});formerBaro({pressure:90000});assert.equal(x.steps,'1245');assert.equal(x.altitude,'111m*');
 x.onShow();bcb({pressure:101325});assert.equal(x.altitude,'0m*');x._lastPressureAt=0;x._pressure=null;bcb({pressure:102000});assert(/^-[0-9]+m\*$/.test(x.altitude));fail(null,1000);assert.equal(x.altitude,'E1000');
 bcb({pressure:0});assert.equal(x.altitude,'UNIT');
 subscriptions['usual.event.SCREEN_AOD']();assert.equal(healthStops,2);assert.equal(baroStops,2);
 x.onDestroy();console.log(name, 'PASS: synced P0 event, reject invalid publisher, persistence, manual calibration, expiry, explicit fallback, phone weather timestamps, date validation, missing data, authoritative steps, Pa/hPa/kPa→metres, WAIT/UNIT/E1000, suspend and resume');
}
