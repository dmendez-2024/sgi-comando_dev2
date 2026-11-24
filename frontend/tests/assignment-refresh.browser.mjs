import assert from 'node:assert/strict';
import {test,before,after} from 'node:test';
const {chromium}=await import(process.env.PLAYWRIGHT_MODULE||'playwright');
const base=process.env.UI_TEST_URL||'http://localhost:5174';
let browser;
before(async()=>{browser=await chromium.launch({headless:true,executablePath:process.env.UI_TEST_BROWSER});});
after(async()=>{await browser?.close()});
const shift=(id,date)=>({id,postId:'post',templateId:'template',localDate:date,shiftCode:'DAY',shiftName:'Diurno',startsAt:`${date}T09:00:00-05:00`,endsAt:`${date}T19:00:00-05:00`,commercialVersion:'v1'});
const assignment=s=>({id:`assignment-${s.id}`,shiftOccurrenceId:s.id,effectiveEmployeeId:'old-person',employeeName:'Agente anterior',status:'PUBLISHED',warnings:[]});
function week(updated=false,company='A'){
 const shifts=[shift('today','2026-11-24'),shift('unchanged','2026-11-27'),updated?shift('added','2026-11-26'):shift('removed','2026-11-25')];
 return {plan:{id:`plan-${company}`,companyId:company,weekStart:'2026-11-23',status:'PUBLISHED'},points:[],posts:[{id:'post',code:'GBAN3',name:'Guardianía',format:'10/5'}],shifts,assignments:shifts.filter(s=>s.id!=='added').map(assignment),summary:{}};
}
async function fixture(run){const page=await browser.newPage();try{await page.clock.install();await run(page)}finally{await page.close()}}
async function ready(page){await page.goto(`${base}/tests/fixtures/assignment-refresh.html`);await page.locator('[data-testid="state"]').filter({hasText:'PUBLISHED'}).waitFor();}
async function waitUntil(fn){for(let i=0;i<100;i++){if(await fn())return;await new Promise(r=>setTimeout(r,20))}assert.fail('No llegó el resultado esperado')}

test('Actualizar muestra el cambio de días publicado; el reloj y volver a la pestaña no consultan automáticamente',()=>fixture(async page=>{
 let changed=false,requests=0;
 await page.route('**/fixture-api/weeks?*',route=>{requests++;return route.fulfill({json:week(changed)})});
 await ready(page);
 assert.match((await page.locator('[data-date="2026-11-25"]').allTextContents()).join(' '),/Agente/);
 changed=true;await page.clock.fastForward(120000);
 await page.evaluate(()=>{window.dispatchEvent(new Event('focus'));window.dispatchEvent(new Event('online'));document.dispatchEvent(new Event('visibilitychange'))});
 await page.waitForTimeout(100);assert.equal(requests,1);
 assert.equal(await page.locator('[data-shift-occurrence="removed"]').count(),1);
 await page.getByRole('button',{name:'Actualizar',exact:true}).click();
 await page.locator('[data-shift-occurrence="added"]').waitFor();
 assert.equal(await page.locator('[data-shift-occurrence="removed"]').count(),0);
 assert.match((await page.locator('[data-date="2026-11-26"]').allTextContents()).join(' '),/Asignar/);
 assert.equal(await page.locator('[data-shift-occurrence="added"] .assignment-card-v05').count(),0);
 assert.equal(await page.locator('[data-shift-occurrence="today"] .assignment-card-v05').count(),1);
 assert.equal(await page.locator('[data-shift-occurrence="unchanged"] .assignment-card-v05').count(),1);
 assert.equal(await page.locator('[data-testid="busy"]').textContent(),'false');
 assert.equal(requests,2);
}));

test('una respuesta manual atrasada no deshace una asignación local posterior',()=>fixture(async page=>{
 let count=0,release;
 const gate=new Promise(resolve=>{release=resolve});
 await page.route('**/fixture-api/weeks?*',async route=>{count++;if(count===2)await gate;return route.fulfill({json:week()})});await ready(page);
 await page.getByRole('button',{name:'Actualizar',exact:true}).click();await waitUntil(()=>count===2);
 await page.clock.fastForward(20000);assert.equal(count,2);
 await page.getByRole('button',{name:'Asignar localmente'}).click();release();
 await waitUntil(async()=>JSON.parse(await page.locator('[data-testid="data"]').textContent()).assignments.some(a=>a.employeeName==='Agente nuevo'));
 await page.waitForTimeout(100);
 const current=JSON.parse(await page.locator('[data-testid="data"]').textContent());
 assert.equal(current.assignments.find(a=>a.shiftOccurrenceId==='unchanged').employeeName,'Agente nuevo');
}));

test('un error manual conserva las celdas y se informa; Actualizar permite reintentar',()=>fixture(async page=>{
 let count=0;
 await page.route('**/fixture-api/weeks?*',route=>{count++;return count===2?route.fulfill({status:503,body:'offline'}):route.fulfill({json:week(count>2)})});await ready(page);
 await page.getByRole('button',{name:'Actualizar',exact:true}).click();await waitUntil(()=>count===2);
 assert.equal(await page.locator('[data-shift-occurrence="today"]').count(),1);
 await waitUntil(async()=>Boolean(await page.locator('[data-testid="errors"]').textContent()));
 assert.match(await page.locator('[data-testid="errors"]').textContent(),/Sin conexión/);
 await page.getByRole('button',{name:'Actualizar',exact:true}).click();
 await page.locator('[data-shift-occurrence="added"]').waitFor();
}));


test('el horario anterior conserva hoy y muestra guiones desde mañana; el nuevo aparece debajo para asignar',()=>fixture(async page=>{
 let updated=false;
 await page.route('**/fixture-api/weeks?*',route=>{
   const data=week(false);data.shifts=data.shifts.filter(s=>s.id!=='unchanged');data.assignments=data.assignments.filter(a=>a.shiftOccurrenceId!=='unchanged');
   if(updated){
     const previous=data.shifts.find(s=>s.id==='removed');
     const next={...previous,id:'new-hours',templateId:'template-v2',commercialVersion:'v2',startsAt:'2026-11-25T08:00:00-05:00',endsAt:'2026-11-25T18:00:00-05:00'};
     data.historicalShifts=[previous];data.shifts=[data.shifts.find(s=>s.id==='today'),next];data.assignments=data.assignments.filter(a=>a.shiftOccurrenceId==='today');
   }
   return route.fulfill({json:data});
 });await ready(page);updated=true;
 await page.getByRole('button',{name:'Actualizar',exact:true}).click();
 await page.locator('[data-shift-occurrence="new-hours"]').waitFor();
 const rows=page.locator('[data-schedule-row]');assert.equal(await rows.count(),2);
 assert.match(await rows.nth(0).locator('h2').textContent(),/09:00.*19:00.*Horario anterior/);
 assert.match(await rows.nth(1).locator('h2').textContent(),/08:00.*18:00/);
 assert.equal(await rows.nth(0).locator('[data-date="2026-11-25"]').textContent(),'—');
 assert.equal(await rows.nth(0).locator('[data-date="2026-11-24"] .assignment-card-v05').count(),1);
 assert.equal(await rows.nth(1).locator('[data-date="2026-11-24"]').textContent(),'—');
 assert.match(await rows.nth(1).locator('[data-date="2026-11-25"]').textContent(),/Asignar/);
 assert.equal(await rows.nth(1).locator('.assignment-card-v05').count(),0);
}));

test('dos revisiones de días con las mismas horas conservan dos filas diferentes',()=>fixture(async page=>{
 await page.route('**/fixture-api/weeks?*',route=>{
   const data=week(false);const previous=data.shifts.find(s=>s.id==='removed');
   data.historicalShifts=[previous];
   data.shifts=[data.shifts.find(s=>s.id==='today'),{...previous,id:'new-calendar',localDate:'2026-11-26',templateId:'calendar-v2',commercialVersion:'v2'}];
   data.assignments=data.assignments.filter(a=>a.shiftOccurrenceId==='today');return route.fulfill({json:data});
 });await ready(page);
 const rows=page.locator('[data-schedule-row]');assert.equal(await rows.count(),2);
 assert.equal(await rows.nth(0).locator('[data-date="2026-11-26"]').textContent(),'—');
 assert.match(await rows.nth(1).locator('[data-date="2026-11-26"]').textContent(),/Asignar/);
 assert.equal(await rows.nth(1).locator('.assignment-card-v05').count(),0);
}));
