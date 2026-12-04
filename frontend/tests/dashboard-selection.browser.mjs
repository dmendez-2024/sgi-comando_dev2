import assert from 'node:assert/strict';
import {test} from 'node:test';
const {chromium}=await import(process.env.PLAYWRIGHT_MODULE||'playwright');
const base=process.env.UI_TEST_URL||'http://localhost:5186';

test('dashboard: cambia selector, consultas, tendencia y atención con la franja elegida',async()=>{
  const browser=await chromium.launch({headless:true,executablePath:process.env.UI_TEST_BROWSER});
  const page=await browser.newPage({timezoneId:'Asia/Tokyo'});
  try{
    await page.clock.install({time:new Date('2026-12-03T15:00:00Z')});
    const requests=[];
    const notifications=[
      ['Antes del diurno','2026-12-03T06:59:59-05:00'],
      ['Inicio diurno','2026-12-03T07:00:00-05:00'],
      ['Fin diurno','2026-12-03T18:59:59-05:00'],
      ['Inicio nocturno','2026-12-03T19:00:00-05:00'],
      ['Fin nocturno','2026-12-04T06:59:59-05:00'],
      ['Siguiente diurno','2026-12-04T07:00:00-05:00'],
    ].map(([title,occurredAt],index)=>({id:String(index),type:'CONSOLE',destination:'Consola',title,occurredAt,status:'PENDING',companyId:'company',clientName:'Cliente',pointName:'Punto'}));
    await page.route('**/api/**',async route=>{
      const url=new URL(route.request().url());requests.push(url);
      const endpoint=url.pathname.split('/').at(-1);
      const payload={
        companies:{items:[]},overview:{rows:[]},territory:{provinces:[]},'point-locations':[],pending:{items:notifications},
        'operational-coverage':{uncoveredPoints:2,evaluatedPoints:3,uncoveredShifts:2,evaluatedShifts:3,coveragePct:33.3,previousUncoveredPoints:1,previousEvaluatedPoints:3},
        metrics:{calculatedAt:'2026-12-03T15:00:00Z',lateReliefs:0,recordedReliefs:0,reliefsOverThreeHours:0,previousLateReliefs:0},
        suitability:{pointsMeetingIdMinimum:0,idEvaluatedPoints:0,idCoveragePct:null,pointsWithFullCompatibility:0,icEvaluatedPoints:0,icCoveragePct:null},
        'consignment-compliance':{nonCompliant:0,expectedExecutions:0,nonCompliancePct:null},
        'supervision-route-compliance':{nonCompliantRoutes:0,evaluatedRoutes:0,nonCompliancePct:null},
        'confirmed-absences':{confirmedAbsences:0},'critical-incidents':{reportedCriticalIncidents:0,activePanicAlarms:0,unresolvedCriticalIncidents:0},
        'human-factor':{calculatedAt:'2026-12-03T15:00:00Z',requiredPersonnel:0,workingPersonnel:0,availablePersonnel:0,balance:0},
        'personnel-rotation':{resignations:0,dismissals:0,totalPersonnel:0,rotationPct:null},
      }[endpoint]??{};
      await route.fulfill({json:payload});
    });
    await page.goto(`${base}/tests/fixtures/dashboard.html`);
    await page.getByRole('cell',{name:'Inicio diurno',exact:true}).waitFor();
    assert.equal(await page.getByRole('combobox',{name:'Semana de cobertura',exact:true}).count(),1);
    await page.getByRole('combobox',{name:'Vista del dashboard'}).selectOption('shift');
    const selector=page.getByRole('combobox',{name:'Turno de cobertura',exact:true});
    await selector.waitFor();
    assert.equal(await selector.locator('option').count(),9);
    assert.equal(await selector.inputValue(),'2026-12-03T12:00:00.000Z');
    await page.getByRole('cell',{name:'Antes del diurno',exact:true}).waitFor({state:'hidden'});
    assert.equal(await page.getByRole('cell',{name:'Fin diurno',exact:true}).count(),1);
    assert.equal(await page.getByRole('cell',{name:'Inicio nocturno',exact:true}).count(),0);
    await page.getByText('Turno seleccionado y anterior',{exact:true}).waitFor();
    for(const endpoint of ['operational-coverage','metrics','suitability','consignment-compliance','supervision-route-compliance','confirmed-absences','personnel-rotation']){
      await page.waitForFunction(()=>document.querySelector('[data-kpi="coverageGap"] .kvalue')?.textContent!=='…');
      assert.ok(requests.some(url=>url.pathname.endsWith('/'+endpoint)&&url.searchParams.get('view')==='shift'&&url.searchParams.get('shiftStart')==='2026-12-03T12:00:00.000Z'),endpoint);
    }
    await selector.selectOption('2026-12-04T00:00:00.000Z');
    await page.getByRole('cell',{name:'Inicio nocturno',exact:true}).waitFor();
    assert.equal(await page.getByRole('cell',{name:'Fin nocturno',exact:true}).count(),1);
    assert.equal(await page.getByRole('cell',{name:'Inicio diurno',exact:true}).count(),0);
    assert.equal(await page.getByRole('cell',{name:'Siguiente diurno',exact:true}).count(),0);
    await selector.selectOption('2026-12-05T12:00:00.000Z');
    await page.getByText('No hay acciones pendientes',{exact:false}).waitFor();
    await page.getByRole('combobox',{name:'Vista del dashboard'}).selectOption('week');
    await page.getByRole('combobox',{name:'Semana de cobertura',exact:true}).waitFor();
    await page.getByRole('cell',{name:'Antes del diurno',exact:true}).waitFor();
    assert.ok(requests.some(url=>url.pathname.endsWith('/metrics')&&url.searchParams.get('view')==='week'&&!url.searchParams.has('period')));
    await page.getByRole('combobox',{name:'Vista del dashboard'}).selectOption('shift');
    await page.clock.fastForward(9*60*60*1000+100);
    assert.equal(await selector.inputValue(),'2026-12-04T00:00:00.000Z');
    assert.equal(await selector.locator('option').count(),9);
    await page.getByRole('cell',{name:'Inicio nocturno',exact:true}).waitFor();
  }finally{await browser.close();}
});
