(async()=>{const tabs=await(await fetch('http://127.0.0.1:9555/json')).json();const t=tabs.find(t=>t.type==='page');
const ws=new WebSocket(t.webSocketDebuggerUrl);await new Promise(r=>ws.onopen=r);
ws.onmessage=e=>{const m=JSON.parse(e.data);if(m.id===1){console.log(JSON.stringify(m.result).slice(0,300));process.exit(0)}};
ws.send(JSON.stringify({id:1,method:'Page.navigate',params:{url:process.argv[2]}}));setTimeout(()=>process.exit(1),10000)})();
