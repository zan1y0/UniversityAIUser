<script setup lang="ts">
import {ref,watch,onBeforeUnmount} from 'vue';
import {request} from '../api/client';
import type {PracticeSession,Question} from '../api/generated';
import {track,vImpression} from '../composables/learning';
const props=defineProps<{subjectId:string;attemptId?:string}>();
const emit=defineEmits<{choose:[PracticeSession,Question]}>();
type Group={status:string;message?:string;session?:PracticeSession;recommendationId:string;reasons:Record<string,string>};
const group=ref<Group>(),message=ref(''),busy=ref(false);
let generation=0;
watch(()=>[props.subjectId,props.attemptId],()=>{generation++;group.value=undefined;message.value='';busy.value=false;});
onBeforeUnmount(()=>generation++);
async function load(){
 const run=++generation;group.value=undefined;busy.value=true;message.value='正在更新推荐';
 try {
  for(let i=0;i<8;i++){
   const g=await request('/practice/learning/recommendations',{method:'POST',body:{subjectId:props.subjectId,attemptId:props.attemptId}}) as Group;
   if(run!==generation)return;
   if(g.status!=='pending'){group.value=g;message.value=g.message||'';return;}
   await new Promise(resolve=>setTimeout(resolve,600));
   if(run!==generation)return;
  }
  message.value='本次作答已保存，可以继续练习或稍后刷新推荐';
 } catch(e){if(run===generation)message.value=e instanceof Error?e.message:'推荐暂时不可用';}
 finally{if(run===generation)busy.value=false;}
}
function item(q:Question){return {source:'recommendation',itemId:q.id,recommendationId:group.value!.recommendationId,attemptId:props.attemptId};}
function choose(q:Question){track('click',item(q));emit('choose',group.value!.session!,q);}
</script>
<template>
<section class="card">
<button class="btn secondary" :disabled="busy || !subjectId" @click="load">{{ attemptId?'练习同类题':'为你推荐' }}</button>
<p role="status">{{message}}</p>
<div v-for="q in group?.session?.questions" :key="q.id" v-impression="item(q)" class="rail-item">
<button class="btn secondary" @click="choose(q)">{{q.stem}}</button>
<span>{{({easy:'基础',medium:'中等',hard:'困难'} as Record<string,string>)[q.difficultyGrade || q.difficulty]}} · {{group?.reasons[q.id]}}</span>
</div>
</section>
</template>
