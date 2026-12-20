import assert from 'node:assert/strict';
import {readFile} from 'node:fs/promises';
import test from 'node:test';
import ts from 'typescript';
const source=await readFile(new URL('../src/app/routes.ts',import.meta.url),'utf8');
const compiled=ts.transpileModule(source,{compilerOptions:{target:ts.ScriptTarget.ES2022,module:ts.ModuleKind.ESNext}}).outputText;
const {ROUTES,HIDDEN_PAGES,DISABLED_PAGES,routeHref,routeFromPath,safeReturnTo,routeContext}=await import(`data:text/javascript;base64,${Buffer.from(compiled).toString('base64')}`);

test('todas las pantallas tienen rutas únicas y admiten raíz y prefijos de despliegue',()=>{
  assert.equal(new Set(ROUTES.map(r=>r.path)).size,ROUTES.length);
  for(const base of ['', '/', '/dev.comando/', '/comando/'])for(const route of ROUTES){
    const href=routeHref(route.name,base);
    const expected=HIDDEN_PAGES.has(route.name)||DISABLED_PAGES.has(route.name)?undefined:route.name;
    assert.equal(routeFromPath(href,base)?.name,expected);
    assert.equal(routeFromPath(href+'/',base)?.name,expected);
  }
  assert.equal(routeFromPath('/dev.comando-otro/servicios','/dev.comando/'),null);
  assert.equal(routeFromPath('/desconocida','/'),null);
  assert.equal(DISABLED_PAGES.has('Custodias'),true);
  assert.equal(routeFromPath('/custodias-traslados','/'),null,'una pantalla deshabilitada no se abre por URL directa');
  assert.equal(routeFromPath('/dev.comando/operaciones/dotacion/subutilizacion','/dev.comando/'),null);
});
test('retorno de IDENT conserva URL local y rechaza destinos externos, callback y escapes del prefijo',()=>{
  assert.equal(safeReturnTo('/dev.comando/servicios?q=1#contenido','/dev.comando/'),'/dev.comando/servicios?q=1#contenido');
  for(const value of [null,'https://otro.test/','//otro.test/','/\\otro.test/','/dev.comando/oauth/callback?code=x','/dev.comando/../fuera','/dev.comando-otro/'])assert.equal(safeReturnTo(value,'/dev.comando/'),'/dev.comando/');
});
test('el contexto de navegación acepta solo identificadores conocidos',()=>{
  assert.deepEqual(routeContext({attentionCase:'case:1',companyId:'c1',conversationId:12,notificationId:null,token:'secreto'}),{attentionCase:'case:1',companyId:'c1'});
  assert.deepEqual(routeContext(null),{});
});
