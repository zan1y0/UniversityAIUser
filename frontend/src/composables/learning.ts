import { onBeforeUnmount, watch, type Directive } from 'vue';
import { request } from '../api/client';
import { useAppStore } from '../stores/app';

export interface Item { itemId: string; source: string; itemType?: string; recommendationId?: string; attemptId?: string; phase?: string }
let queue: object[] = [];
let owner = '', sessionId = '', sending = false;
let timer: ReturnType<typeof setTimeout>;
async function flush() {
  if (sending || !queue.length) return;
  if (useAppStore().user?.id !== owner) { queue = []; return; }
  const batch = queue.splice(0, 40), user = owner;
  sending = true;
  try { await request('/practice/learning/events', {method:'POST',body:{events:batch}}); }
  catch { if (user === owner) queue = [...batch,...queue].slice(0,200); }
  finally { sending = false; if(queue.length) { clearTimeout(timer); timer=setTimeout(flush,1500); } }
}
export function track(eventType: string, item: Item, durationMs?: number) {
  const app = useAppStore();
  if(!app.user?.id) return;
  if(owner !== app.user.id) { queue=[]; owner=app.user.id; sessionId=crypto.randomUUID(); }
  queue.push({eventId:crypto.randomUUID(),eventType,itemType:'question',...item,sessionId,timestamp:new Date().toISOString(),durationMs});
  if(queue.length>=40) void flush(); else {clearTimeout(timer);timer=setTimeout(flush,400);}
}
const observers = new WeakMap<Element,IntersectionObserver>();
function observe(el:Element,item:Item) {
  observers.get(el)?.disconnect();
  const observer=new IntersectionObserver(entries=>{
    if(entries.some(x=>x.isIntersecting) && !document.hidden) { track('impression',item); observer.disconnect(); }
  });
  observers.set(el,observer); observer.observe(el);
}
export const vImpression: Directive<Element,Item> = {
  mounted(el,b) { observe(el,b.value); },
  updated(el,b) { if(JSON.stringify(b.oldValue)!==JSON.stringify(b.value)) observe(el,b.value); },
  unmounted(el) { observers.get(el)?.disconnect(); }
};
export function useQuestionTime(context:()=>Item | null) {
  let current: Item | null=null, elapsed=0, last=performance.now(), activeUntil=last+30000, visible=!document.hidden;
  function tick() {
    const now=performance.now();
    if(visible) elapsed+=Math.max(0,Math.min(activeUntil,now)-last);
    last=now;
  }
  function activity() { tick(); activeUntil=last+30000; }
  function visibility() { tick();visible=!document.hidden;if(visible) activity(); }
  function finish() { tick(); if(current && elapsed>0) track('dwell',current,Math.round(elapsed)); elapsed=0; }
  watch(()=>JSON.stringify(context()),()=>{finish();current=context();if(current)track('detail',current);activity();},{immediate:true});
  const inputs=['pointerdown','keydown','scroll','pointermove'];
  inputs.forEach(n=>window.addEventListener(n,activity,{passive:true}));
  document.addEventListener('visibilitychange',visibility);
  onBeforeUnmount(()=>{finish();inputs.forEach(n=>window.removeEventListener(n,activity));document.removeEventListener('visibilitychange',visibility);});
  const submissions=new Map<string,{key:string;durationMs:number}>();
  return (identity:string)=>{ tick(); if(!submissions.has(identity)) submissions.set(identity,{key:crypto.randomUUID(),durationMs:Math.round(elapsed)}); return submissions.get(identity)!; };
}
