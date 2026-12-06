import assert from 'node:assert/strict';
import {test,before,after} from 'node:test';
const {chromium}=await import(process.env.PLAYWRIGHT_MODULE||'playwright');
const base=process.env.UI_TEST_URL||'http://localhost:5174';
let browser;
before(async()=>{browser=await chromium.launch({headless:true,executablePath:process.env.UI_TEST_BROWSER});});
after(async()=>{await browser?.close();});
const report={reportId:'00000001-0000-0000-0000-000000000001',type:'FINDING',category:'Orden',title:'Hallazgo de prueba',description:'Prueba de borrador',severity:'LOW',status:'CONFIRMED',occurredAt:new Date().toISOString(),createdAt:new Date().toISOString(),username:'operador',pointName:'Punto de prueba',postName:'Puesto de prueba',photoCount:0};
async function fixture(run,{path='/servicios',role='presidente',ident=false}={}){
  const page=await browser.newPage({viewport:{width:1440,height:900}});
  page.setDefaultTimeout(7000);
  const requests=[];
  await page.addInitScript(role=>{localStorage.setItem('sgi-uat-user',role)},role);
  await page.route('**/api/**',async route=>{
    const url=new URL(route.request().url()),path=url.pathname.replace(/^\/dev\.comando/,'');requests.push(path);
    const data=path.endsWith('/ident-config')?{enabled:ident,identUrl:base+'/ident-test',clientId:'comando-test'}:path.endsWith('/me/platforms')?{count:1,platforms:[]}:path==='/api/features'?{uatTools:false}:path==='/api/context'?{country:'Ecuador',territoryCatalogSource:'CORE'}:path.includes('notifications')?{total:0,items:[]}:path==='/api/operational-reports'?[report]:[];
    await route.fulfill({json:data});
  });
  if(ident){
    await page.route('**/ident-test/oauth2/authorize**',async route=>{
      const url=new URL(route.request().url()),callback=new URL(url.searchParams.get('redirect_uri'));
      callback.searchParams.set('code','test-code');callback.searchParams.set('state',url.searchParams.get('state'));
      await route.fulfill({status:302,headers:{location:callback.href}});
    });
    await page.route('**/ident-test/oauth2/token',route=>route.fulfill({json:{access_token:'test.'+Buffer.from(JSON.stringify({exp:Math.floor(Date.now()/1000)+600,groups:['PRESIDENTE']})).toString('base64url')+'.test',expires_in:600,token_type:'Bearer'}}));
  }
  try{await page.goto(base+path);await page.locator('.sgi-shell').waitFor();await run(page,requests);}finally{await page.close();}
}
async function at(page,path,title){await page.waitForURL(base+path);await page.waitForFunction(title=>document.title===title+' · SGI: Comando',title);}
const link=(page,name)=>page.locator('#cj-navigation').getByRole('link',{name,exact:true});

test('URL directa, recarga, títulos, enlaces y Atrás/Adelante sin entradas duplicadas',()=>fixture(async page=>{
  await at(page,'/servicios','Servicios');
  assert.equal(await link(page,'Servicios').getAttribute('href'),'/servicios');
  await page.reload();await at(page,'/servicios','Servicios');
  await link(page,'Auditoría').click();await at(page,'/auditoria','Auditoría');
  await link(page,'Auditoría').click();
  await page.goBack();await at(page,'/servicios','Servicios');
  await page.goForward();await at(page,'/auditoria','Auditoría');
  await page.reload();await at(page,'/auditoria','Auditoría');
  await page.goBack();await at(page,'/servicios','Servicios');
}));
test('enlaces permiten abrir la pantalla en otra pestaña',()=>fixture(async page=>{
  const [popup]=await Promise.all([page.context().waitForEvent('page'),link(page,'Auditoría').click({modifiers:['Control']})]);
  await popup.waitForURL(base+'/auditoria');await popup.close();
  await at(page,'/servicios','Servicios');
}));
test('ruta desconocida muestra recuperación al inicio',()=>fixture(async page=>{
  await at(page,'/no-existe','Página no encontrada');
  await page.getByRole('link',{name:'Volver al inicio'}).click();await at(page,'/','Comando Operacional');
},{path:'/no-existe'}));
test('Monitor normaliza URL directa a Consola y conserva la restricción al recargar',()=>fixture(async page=>{
  await at(page,'/consola','Consola');
  assert.equal(await page.locator('#cj-navigation a').count(),1);
  await page.reload();await at(page,'/consola','Consola');
},{role:'monitor'}));
test('Comunicación bloquea acceso directo para roles sin acceso en el menú',()=>fixture(async page=>{
  await at(page,'/comunicacion','Sin acceso');
  assert.equal(await page.getByRole('heading',{name:'Sin acceso',exact:true,level:2}).count(),1);
},{role:'agente',path:'/comunicacion'}));
test('simulador UAT deshabilitado tampoco se monta con URL directa',()=>fixture(async page=>{
  await page.getByRole('heading',{name:'Herramienta UAT deshabilitada'}).waitFor();
  assert.equal(await link(page,'Simulador Agente (UAT)').count(),0);
},{path:'/simulador-agente'}));
test('Novedades: cancelar Atrás conserva borrador; descartar permite Atrás y Adelante',()=>fixture(async page=>{
  await link(page,'Novedades').click();await at(page,'/novedades','Novedades');
  await page.getByText('Prueba de borrador',{exact:true}).click();
  const comment=page.getByRole('textbox',{name:'Comentario de revisión'});
  await comment.fill('Revisión sin guardar');
  await page.evaluate(()=>history.back());
  await page.getByRole('alertdialog').waitFor();await at(page,'/novedades','Novedades');
  await page.getByRole('button',{name:'Cancelar',exact:true}).click();
  assert.equal(await comment.inputValue(),'Revisión sin guardar');
  await page.evaluate(()=>history.back());
  await page.getByRole('button',{name:'Descartar cambios',exact:true}).click();
  await at(page,'/servicios','Servicios');
  await page.goForward();await at(page,'/novedades','Novedades');
  assert.equal(await page.getByRole('dialog').count(),0);
},{role:'coord'}));
test('IDENT conserva ruta, consulta y fragmento al autenticar y recargar; permite Atrás',()=>fixture(async page=>{
  await at(page,'/servicios?q=1#contenido','Servicios');
  await link(page,'Auditoría').click();await at(page,'/auditoria','Auditoría');
  const index=await page.evaluate(()=>history.state.sgiNavigation.index);
  await page.reload();await page.locator('.sgi-shell').waitFor();await at(page,'/auditoria','Auditoría');
  assert.equal(await page.evaluate(()=>history.state.sgiNavigation.index),index);
  await page.goBack();await at(page,'/servicios?q=1#contenido','Servicios');
},{ident:true,path:'/servicios?q=1#contenido'}));

test('IDENT: cerrar sesión y volver con Atrás lleva al ingreso',()=>fixture(async page=>{
  await page.route('**/ident-test/salir',route=>route.fulfill({contentType:'text/html',body:'<h1>Sesión cerrada de prueba</h1>'}));
  await page.route('**/ident-test/ingresar',route=>route.fulfill({contentType:'text/html',body:'<h1>Ingreso de prueba</h1>'}));
  await link(page,'Auditoría').click();await at(page,'/auditoria','Auditoría');
  await page.getByRole('button',{name:/Menú de usuario:/}).click();
  await page.getByRole('button',{name:'Cerrar sesión',exact:true}).click();
  await page.waitForURL(base+'/ident-test/salir');
  await page.goBack();await page.waitForURL(base+'/ident-test/ingresar');
  assert.equal(await page.locator('.sgi-shell').count(),0);
},{ident:true}));

test('Novedades: Adelante también permite cancelar sin perder el borrador',()=>fixture(async page=>{
  await link(page,'Novedades').click();await at(page,'/novedades','Novedades');
  await link(page,'Auditoría').click();await at(page,'/auditoria','Auditoría');
  await page.goBack();await at(page,'/novedades','Novedades');
  await page.getByText('Prueba de borrador',{exact:true}).click();
  const comment=page.getByRole('textbox',{name:'Comentario de revisión'});
  await comment.fill('Borrador al avanzar');
  await page.evaluate(()=>history.forward());await page.getByRole('alertdialog').waitFor();
  await page.getByRole('button',{name:'Cancelar',exact:true}).click();
  await at(page,'/novedades','Novedades');assert.equal(await comment.inputValue(),'Borrador al avanzar');
  await page.evaluate(()=>history.forward());
  await page.getByRole('button',{name:'Descartar cambios',exact:true}).click();
  await at(page,'/auditoria','Auditoría');
},{role:'coord'}));
