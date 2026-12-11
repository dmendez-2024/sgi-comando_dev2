import {describe,it} from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import vm from 'node:vm';

describe('aviso push de Monitoreo',()=>{
  it('muestra solo un aviso genérico y abre la bandeja existente',async()=>{
    const listeners=new Map();
    const shown=[];
    let focused=false, messaged=false;
    const windowClient={url:'https://apps.cajamarca.ec/comando/',
      focus:async()=>{focused=true},postMessage:()=>{messaged=true}};
    const self={registration:{scope:'https://apps.cajamarca.ec/comando/',
      showNotification:async(...args)=>shown.push(args)},
      addEventListener:(name,handler)=>listeners.set(name,handler)};
    const clients={matchAll:async()=>[windowClient],openWindow:async()=>{throw Error('No debía abrir otra pestaña')}};
    vm.runInNewContext(fs.readFileSync(new URL('../public/alarm-push-sw.js',import.meta.url),'utf8'),{self,clients});
    let task;
    listeners.get('push')({waitUntil:promise=>{task=promise}});
    await task;
    assert.match(shown[0][0],/Alarma de seguridad/);
    assert.doesNotMatch(JSON.stringify(shown),/cliente|puesto|empleado/i);
    listeners.get('notificationclick')({notification:{close(){}},waitUntil:promise=>{task=promise}});
    await task;
    assert.equal(focused,true);
    assert.equal(messaged,true);
  });
});
