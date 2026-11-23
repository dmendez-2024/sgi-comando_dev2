import assert from 'node:assert/strict';
import {test,before,after} from 'node:test';
const {chromium}=await import(process.env.PLAYWRIGHT_MODULE||'playwright');
const base=process.env.UI_TEST_URL||'http://localhost:5174';
let browser;
before(async()=>{browser=await chromium.launch({headless:true,executablePath:process.env.UI_TEST_BROWSER});});
after(async()=>{await browser?.close();});
async function fixture(run,{width=1440,role='presidente',saved,uat=false,colorScheme='light'}={}){
  const page=await browser.newPage({viewport:{width,height:900},colorScheme});
  page.setDefaultTimeout(5000);
  await page.addInitScript(({role,saved})=>{
    localStorage.setItem('sgi-uat-user',role);
    if(saved!==undefined&&!sessionStorage.getItem('sidebar-seeded')){localStorage.setItem('cj-sidebar-collapsed',saved);sessionStorage.setItem('sidebar-seeded','true')}
  },{role,saved});
  await page.route('**/api/**',async route=>{
    const path=new URL(route.request().url()).pathname.replace(/^\/dev\.comando/,'');
    const data=path.endsWith('/ident-config')?{enabled:false}:path==='/api/features'?{uatTools:uat}:path==='/api/context'?{country:'Ecuador',territoryCatalogSource:'CORE'}:path.includes('notifications')?{total:0,items:[]}:[];
    await route.fulfill({json:data});
  });
  try{await page.goto(base);await page.locator('.sgi-shell').waitFor();await run(page);}finally{await page.close();}
}
const shell=page=>page.locator('.sgi-shell');
const side=page=>page.locator('#cj-navigation');
async function widthIs(page,width){await page.waitForFunction(expected=>Math.round(document.getElementById('cj-navigation')?.getBoundingClientRect().width)===expected,width);}
async function focused(page,selector){assert.equal(await page.locator(selector).evaluate(node=>node===document.activeElement),true);}

test('escritorio: 248/72 px, preferencia persistente y control siempre visible',()=>fixture(async page=>{
  await widthIs(page,248);
  await page.getByRole('button',{name:'Colapsar menú',exact:true}).click();await widthIs(page,72);
  assert.equal(await page.evaluate(()=>localStorage.getItem('cj-sidebar-collapsed')),'true');
  assert.equal(await page.getByRole('button',{name:'Servicios',exact:true}).count(),0);
  assert.equal(await page.getByRole('button',{name:'Expandir menú',exact:true}).isVisible(),true);
  await page.reload();await widthIs(page,72);
  await page.getByRole('button',{name:'Expandir menú',exact:true}).click();await widthIs(page,248);
  assert.equal(await page.evaluate(()=>localStorage.getItem('cj-sidebar-collapsed')),'false');
}));

test('tableta: expansión temporal, recarga compacta y preferencia de escritorio intacta',()=>fixture(async page=>{
  await widthIs(page,72);
  await page.getByRole('button',{name:'Expandir menú',exact:true}).click();await widthIs(page,248);
  assert.equal(await page.evaluate(()=>localStorage.getItem('cj-sidebar-collapsed')),'true');
  await page.reload();await widthIs(page,72);
  await page.setViewportSize({width:1440,height:900});await widthIs(page,72);
  await page.getByRole('button',{name:'Expandir menú',exact:true}).click();await widthIs(page,248);
  await page.setViewportSize({width:1024,height:900});await widthIs(page,72);
  await page.getByRole('button',{name:'Expandir menú',exact:true}).click();await widthIs(page,248);
  await page.setViewportSize({width:1440,height:900});await widthIs(page,248);
},{width:1024,saved:'true'}));

for(const [width,mode,expected] of [[767,'mobile',null],[768,'tablet',72],[1279,'tablet',72],[1280,'desktop',248]])test(`corte ${width}px: ${mode}`,()=>fixture(async page=>{
  assert.equal(await shell(page).getAttribute('data-sidebar-mode'),mode);
  if(expected)await widthIs(page,expected);
  assert.equal(await page.getByRole('button',{name:'Abrir menú',exact:true}).isVisible(),mode==='mobile');
  assert.equal(await side(page).evaluate(node=>node.inert),mode==='mobile');
  assert.equal(await page.evaluate(()=>document.documentElement.scrollWidth>window.innerWidth),false);
},{width}));

test('popover: portal a la derecha, flechas, extremos, Tab, Escape y navegación al título',()=>fixture(async page=>{
  const group=page.getByRole('button',{name:'Operaciones',exact:true});
  await group.press('ArrowDown');
  const menu=page.getByRole('menu',{name:'Operaciones',exact:true});
  await page.waitForFunction(()=>document.activeElement?.getAttribute('role')==='menuitem');
  assert.equal(await menu.evaluate(node=>Boolean(node.closest('#cj-layers'))),true);
  assert.equal(await page.evaluate(()=>{const s=document.getElementById('cj-navigation').getBoundingClientRect(),p=document.querySelector('.cj-sidebar-popup').getBoundingClientRect();return p.left>=s.right&&p.top>=0&&p.bottom<=innerHeight}),true);
  await page.keyboard.press('End');await focused(page,'.cj-sidebar-popup button:last-child');
  await page.keyboard.press('ArrowDown');await focused(page,'.cj-sidebar-popup button:first-of-type');
  await page.keyboard.press('Tab');await focused(page,'#cj-navigation button[aria-label="Recurso Humano"]');
  assert.equal(await menu.count(),0);
  await group.click();await page.keyboard.press('Escape');
  await focused(page,'#cj-navigation button[aria-label="Operaciones"]');
  await group.click();
  await page.getByRole('menuitem',{name:'Novedades',exact:true}).click();
  await page.waitForFunction(()=>document.activeElement?.id==='cj-page-title');
  assert.equal(await menu.count(),0);
  assert.equal(await group.evaluate(node=>node.classList.contains('active')),true);
  await group.click();
  await focused(page,'.cj-sidebar-popup button[aria-current="page"]');
},{width:1024,colorScheme:'dark'}));

test('popover cierra al pulsar fuera, al cambiar de grupo y al pasar a móvil',()=>fixture(async page=>{
  await page.getByRole('button',{name:'Operaciones',exact:true}).click();
  await page.locator('#cj-page-title').click();
  assert.equal(await page.getByRole('menu',{name:'Operaciones',exact:true}).count(),0);
  await page.getByRole('button',{name:'Operaciones',exact:true}).click();
  await page.getByRole('button',{name:'Reportes',exact:true}).click();
  assert.equal(await page.getByRole('menu',{name:'Operaciones',exact:true}).count(),0);
  assert.equal(await page.getByRole('menu',{name:'Reportes',exact:true}).count(),1);
  await page.setViewportSize({width:767,height:900});
  await page.waitForFunction(()=>document.querySelector('.sgi-shell')?.getAttribute('data-sidebar-mode')==='mobile');
  assert.equal(await page.locator('.cj-sidebar-popup').count(),0);
  assert.equal(await side(page).evaluate(node=>node.inert),true);
},{width:1024}));

test('móvil 767: cierre por fondo, teclado y cambio a tableta sin dejar fondo inerte',()=>fixture(async page=>{
  await page.getByRole('button',{name:'Abrir menú',exact:true}).click();
  await focused(page,'.cj-mobile-nav-close');
  assert.equal(await page.locator('main').evaluate(node=>node.inert),true);
  await page.locator('.mobile-nav-backdrop').click({position:{x:700,y:100}});
  await focused(page,'.mobile-nav-toggle');
  await page.getByRole('button',{name:'Abrir menú',exact:true}).click();
  await page.setViewportSize({width:768,height:900});await widthIs(page,72);
  assert.equal(await page.locator('main').evaluate(node=>node.inert),false);
  assert.equal(await page.locator('[inert]').count(),0);
  await focused(page,'.cj-sidebar-toggle');
},{width:767}));

test('conserva filtros de visibilidad de Comunicación y herramientas UAT',()=>fixture(async page=>{
  await page.getByRole('button',{name:'Operaciones',exact:true}).click();
  assert.equal(await page.getByRole('menuitem',{name:'Comunicación',exact:true}).count(),0);
  assert.equal(await page.getByRole('menuitem',{name:'Simulador Agente (UAT)',exact:true}).count(),0);
},{width:1024,role:'agente'}));

test('Monitor conserva solo Consola y puede colapsar el menú',()=>fixture(async page=>{
  assert.equal(await side(page).getByRole('button',{name:'Consola',exact:true}).count(),1);
  assert.equal(await page.getByRole('button',{name:'Operaciones',exact:true}).count(),0);
  await page.getByRole('button',{name:'Colapsar menú',exact:true}).click();await widthIs(page,72);
},{role:'monitor'}));
