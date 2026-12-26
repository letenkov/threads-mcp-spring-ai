<script setup>
// Project a trefoil as short, depth-sorted lengths of parallel thread.
const tau=2*Math.PI
const point=t=>{
  const x= Math.sin(t)+2*Math.sin(2*t),y=Math.cos(t)-2*Math.cos(2*t)
  return [250+65*x+22*y,204-19*x+55*y,Math.sin(3*t)]
}
const num=n=>n.toFixed(1)
function edge(t,w) {
  const [x,y,z]=point(t),[u,v]=point(t+.0001)
  const scale=w*(38+7*Math.cos(t*3+.4))/Math.hypot(u-x,v-y)
  return num(x+(v-y)*scale)+' '+num(y-(u-x)*scale)
}
const lengths=Array.from({length:96},(_,i)=>{
  const t=i*tau/96
  const path=(w,reverse=false)=>{
    let a=[0,.25,.5,.75,1.015].map(k=>edge(t+k*tau/96,w))
    return (reverse?a.reverse():a).join('L')
  }
  const lines=Array.from({length:23},(_,j)=>'M'+path(Math.sin((j/22-.5)*Math.PI))).join('')
  return {z:point(t+tau/192)[2],fill:'M'+path(-1)+'L'+path(1,true)+'Z',lines}
}).sort((a,b)=>a.z-b.z)
</script>
<template>
  <svg class="knot" viewBox="0 -22 500 450" aria-hidden="true">
    <g v-for="(len,i) in lengths" :key="i">
      <path :d="len.fill" fill="var(--strand)" stroke="var(--strand)" stroke-width="1"/>
      <path :d="len.lines" stroke="currentColor" fill="none" stroke-width="1.45" stroke-linecap="round"/>
    </g>
  </svg>
</template>
