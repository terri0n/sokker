<%@ page contentType="text/html; charset=UTF-8" pageEncoding="UTF-8" %>
<!DOCTYPE html>
<html lang="es">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<meta name="csrf-token" content="${sqliteDiagnosticCsrf}">
<title>Diagnóstico SQLite - Sokker Asistente</title>
<style>
:root{color-scheme:light dark;font-family:system-ui,-apple-system,"Segoe UI",sans-serif}
body{margin:0;background:Canvas;color:CanvasText}
main{max-width:900px;margin:40px auto;padding:0 20px}
h1{font-size:1.8rem;margin-bottom:8px}.muted{opacity:.75}
.panel{border:1px solid color-mix(in srgb,CanvasText 20%,transparent);border-radius:12px;padding:20px;margin:20px 0}
button,input{font:inherit;padding:10px 12px;border-radius:8px}
button{border:0;background:#1769aa;color:white;cursor:pointer}
button:disabled{opacity:.5;cursor:wait}
input{width:min(100%,420px);border:1px solid #888;background:Canvas;color:CanvasText}
.notice{border-left:4px solid #c58b18;padding:12px 14px;background:color-mix(in srgb,#c58b18 10%,Canvas);margin:18px 0}
#status{margin:14px 0;font-weight:600}
pre{white-space:pre-wrap;overflow-wrap:anywhere;background:color-mix(in srgb,CanvasText 6%,Canvas);padding:16px;border-radius:8px;max-height:60vh;overflow:auto}
.actions{display:flex;gap:10px;flex-wrap:wrap}.error{color:#d33}
</style>
</head>
<body>
<main>
<h1>Diagnóstico de base de datos SQLite</h1>
<p class="muted">Sokker Asistente · Herramienta de diagnóstico de solo lectura</p>
<div class="notice"><strong>Acceso protegido:</strong> introduce la clave de diagnóstico configurada en Tomcat. No necesitas iniciar sesión en Sokker Asistente; esta herramienta funciona aunque SQLite impida arrancar la aplicación.</div>
<section class="panel">
<h2>1. Analizar base de datos</h2>
<p>Se analizará <code>asistente.db</code> en la carpeta indicada por la variable <code>path</code> de <code>conf/server.xml</code>. No selecciones ni subas ningún fichero.</p>
<p>La conexión utiliza el controlador Xerial SQLite JDBC en modo de solo lectura. No se ejecutan migraciones ni operaciones de reparación.</p>
<p><label for="diagnostic-key">Clave de diagnóstico de Tomcat</label></p>
<p><input id="diagnostic-key" type="password" autocomplete="current-password" spellcheck="false"></p>
<button id="run">Analizar base de datos</button>
<div id="status" role="status" aria-live="polite">Preparado para analizar la base configurada.</div>
</section>
<section class="panel">
<h2>2. Informe</h2>
<div class="actions">
<button id="download" disabled>Descargar informe TXT</button>
<button id="copy" disabled>Copiar informe</button>
</div>
<pre id="report">El informe aparecerá aquí.</pre>
</section>
</main>
<script>
(function(){
"use strict";
const run=document.getElementById("run"),download=document.getElementById("download");
const copy=document.getElementById("copy"),status=document.getElementById("status");
const report=document.getElementById("report"),key=document.getElementById("diagnostic-key");
const csrf=document.querySelector('meta[name="csrf-token"]').content;
let reportText="";
run.addEventListener("click",async function(){
 run.disabled=true;download.disabled=true;copy.disabled=true;
 status.textContent="Analizando la base de datos configurada con SQLite JDBC…";
 status.className="";reportText="";
 try{
  const response=await fetch("sqlite-diagnostic",{method:"POST",headers:{
   "X-CSRF-Token":csrf,"X-SQLite-Diagnostic-Key":key.value,"Accept":"text/plain"
  },credentials:"same-origin"});
  const body=await response.text();
  if(!response.ok)throw new Error(body||("HTTP "+response.status));
  reportText=body;report.textContent=body;
  status.textContent="Análisis terminado. Revisa el informe.";
  download.disabled=false;copy.disabled=false;
 }catch(e){
  reportText="DIAGNOSTIC FAILED\n"+(e&&e.message?e.message:String(e));
  report.textContent=reportText;status.textContent="No se pudo completar el diagnóstico.";
  status.className="error";download.disabled=false;copy.disabled=false;
 }finally{run.disabled=false;}
});
download.addEventListener("click",function(){
 if(!reportText)return;
 const blob=new Blob([reportText],{type:"text/plain;charset=utf-8"});
 const url=URL.createObjectURL(blob),a=document.createElement("a");
 a.href=url;a.download="sqlite-diagnostic-"+new Date().toISOString().replace(/[:.]/g,"-")+".txt";
 document.body.appendChild(a);a.click();a.remove();URL.revokeObjectURL(url);
});
copy.addEventListener("click",async function(){
 try{await navigator.clipboard.writeText(reportText);status.textContent="Informe copiado al portapapeles.";}
 catch(e){status.textContent="Could not copy automatically. Select and copy the report manually.";status.className="error";}
});
})();
</script>
</body>
</html>