import assert from 'node:assert/strict';
import {test} from 'node:test';
const {chromium}=await import(process.env.PLAYWRIGHT_MODULE||'playwright');
const base=process.env.UI_TEST_URL||'http://localhost:5187';
test('las cinco tarjetas comparan períodos equivalentes, incluyendo turno nocturno anterior',async()=>{
 const browser=await chromium.launch({headless:true,executablePath:process.env.UI_TEST_BROWSER});
 const page=await browser.newPage();const requests=[];
 try{
  await page.clock.install({time:new Date('2026-12-03T15:00:00Z')});
  await page.route('**/api/**',async route=>{
   const url=new URL(route.request().url());requests.push(url);
   const previous=url.searchParams.get('view')==='shift'?url.searchParams.get('shiftStart')==='2026-12-03T00:00:00.000Z':url.searchParams.get('weekStart')==='2026-11-23';
   const endpoint=url.pathname.split('/').at(-1);
   const data={companies:{items:[]},overview:{rows:[]},territory:{provinces:[]},'point-locations':[],pending:{items:[]},
    suitability:{pointsMeetingIdMinimum:previous?75:80,idEvaluatedPoints:100,idCoveragePct:previous?75:80,pointsWithFullCompatibility:previous?100:90,icEvaluatedPoints:100,icCoveragePct:previous?100:90},
    'confirmed-absences':{confirmedAbsences:previous?10:8},
    'personnel-rotation':{resignations:1,dismissals:1,pointClosureExclusions:0,totalPersonnel:100,rotationPct:previous?4:2},
    'critical-incidents':{reportedCriticalIncidents:9,activePanicAlarms:1,unresolvedCriticalIncidents:8,available:true,previousAvailable:true,previousReportedCriticalIncidents:10},
   }[endpoint]??{};
   await route.fulfill({json:data});
  });
  await page.goto(`${base}/tests/fixtures/dashboard.html`);
  const expected={idCoverage:'▲ 5.0 pp',icCoverage:'▼ 10.0 pp',faltos:'▼ 20.0%',critical:'▼ 10.0%',rotation:'▼ 50.0%'};
  for(const [id,text] of Object.entries(expected)){
   const delta=page.locator(`[data-kpi="${id}"] .dash-v6-kpi-comparison`);
   await delta.getByText('vs. período anterior',{exact:true}).waitFor();assert.ok((await delta.textContent()).includes(text));
  }
  await page.getByRole('combobox',{name:'Vista del dashboard'}).selectOption('shift');
  await page.waitForFunction(()=>document.querySelector('[data-kpi="faltos"] .dash-v6-kpi-comparison')?.textContent.includes('▼ 20.0%'));
  for(const name of ['suitability','confirmed-absences','personnel-rotation']){
   assert.ok(requests.some(u=>u.pathname.endsWith('/'+name)&&u.searchParams.get('shiftStart')==='2026-12-03T00:00:00.000Z'),name);
  }
 }finally{await browser.close()}
});
