import {api} from '../api';

let configuredKey:string|null=null;
export const monitorPushAvailable=()=>Boolean(configuredKey);
export async function prepareMonitorPush():Promise<void>{
  try{const config=await api.monitorPushConfig();configuredKey=config.enabled?config.publicKey:null}
  catch{configuredKey=null}
}

function publicKeyBytes(value:string):Uint8Array<ArrayBuffer>{
  const base64=value.replace(/-/g,'+').replace(/_/g,'/').padEnd(Math.ceil(value.length/4)*4,'=');
  const bytes=Uint8Array.from(atob(base64),character=>character.charCodeAt(0));
  if(bytes.length!==65||bytes[0]!==4)throw new Error('La clave pública push no es válida');
  return bytes;
}

/** Se llama al abrir la campana; la autorización nativa depende de ese gesto del usuario. */
export async function registerMonitorPush(requestPermission:boolean):Promise<void>{
  if(!('serviceWorker' in navigator)||!('PushManager' in window)||!('Notification' in window))return;
  if(!configuredKey||Notification.permission==='denied')return;
  if(Notification.permission==='default'){
    if(!requestPermission||await Notification.requestPermission()!=='granted')return;
  }
  const base=import.meta.env.BASE_URL;
  const worker=await navigator.serviceWorker.register(`${base}alarm-push-sw.js`,{scope:base});
  const key=publicKeyBytes(configuredKey);
  let subscription=await worker.pushManager.getSubscription();
  if(subscription?.options.applicationServerKey){
    const previous=new Uint8Array(subscription.options.applicationServerKey);
    if(previous.length!==key.length||previous.some((byte,index)=>byte!==key[index])){
      await subscription.unsubscribe();subscription=null;
    }
  }
  subscription??=await worker.pushManager.subscribe({userVisibleOnly:true,applicationServerKey:key});
  await api.registerMonitorPush(subscription.endpoint);
}
