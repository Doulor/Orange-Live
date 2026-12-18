import test from 'node:test'
import assert from 'node:assert/strict'
import gateway, { forward, provider, safeReply } from './index.mjs'
const env = {APP_TOKEN:'local-test', UPSTREAM_KEY:'up secret', UPSTREAM_URL:'wss://voice.example/v1beta/live', MODEL:'custom-id', VOICES:'Kore,Aoede'}
const get = (path, token='local-test') => new Request('https://worker.example'+path,{headers:{Authorization:'Bearer '+token}})
test('private config, fails closed when missing secrets', async()=>{
  assert.equal((await gateway.fetch(get('/config','invalid'),env)).status,401)
  assert.equal((await gateway.fetch(get('/config'),{})).status,503)
  const r=await gateway.fetch(get('/config'),env)
  assert.equal(r.headers.get('cache-control'),'no-store')
  assert.deepEqual(await r.json(),{model:'custom-id',voices:['Kore','Aoede']})
  assert.equal((await gateway.fetch(get('/live'),env)).status,426)
})
test('provider uses TLS, server key and no client-controlled host',()=>{
  const url=provider(env)
  assert.equal(url.protocol,'https:');assert.equal(url.searchParams.get('key'),env.UPSTREAM_KEY)
  assert.throws(()=>provider({...env,UPSTREAM_URL:'ws://host/live'}))
})
test('server rebuilds setup, forces model, allows only advertised voices',()=>{
  const msg={setup:{model:'evil',tools:[{}],generationConfig:{speechConfig:{voiceConfig:{prebuiltVoiceConfig:{voiceName:'Aoede'}}}}}}
  const {setup}=forward(msg,env,false)
  assert.equal(setup.model,env.MODEL); assert.equal(setup.tools,undefined)
  assert.equal(setup.generationConfig.speechConfig.voiceConfig.prebuiltVoiceConfig.voiceName,'Aoede')
  assert.throws(()=>forward(msg,env,true)); assert.throws(()=>forward({realtimeInput:{text:'hi'}},env,false))
  msg.setup.generationConfig.speechConfig.voiceConfig.prebuiltVoiceConfig.voiceName='other'
  assert.throws(()=>forward(msg,env,false))
})
test('only supported live inputs are forwarded',()=>{
  for(const realtimeInput of [{text:'你好'},{audio:{mimeType:'audio/pcm;rate=16000',data:'AQI='}},{audioStreamEnd:true}]){
    assert.deepEqual(forward({realtimeInput},env,true),{realtimeInput})
  }
  assert.throws(()=>forward({realtimeInput:{video:{}}},env,true))
  assert.throws(()=>forward({realtimeInput:{text:'hi'},setup:{}},env,true))
})
test('upstream errors cannot echo provider credentials',()=>{
  assert.equal(safeReply(JSON.stringify({error:{message:env.UPSTREAM_KEY}})).includes(env.UPSTREAM_KEY),false)
  assert.equal(safeReply('{"setupComplete":{}}'),'{"setupComplete":{}}')
})
