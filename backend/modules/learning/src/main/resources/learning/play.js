(function (d) {
  // A page inside another page of the same course uses the same record, where the browser allows it.
  try { if (window.parent !== window && window.parent.__play) { window.__play = window.parent.__play; window.API = window.parent.API; window.API_1484_11 = window.parent.API_1484_11; return } } catch (e) { /* sealed */ }
  var v = d.values, error = '0', running = false, dirty = false
  function send() {
    if (!dirty) return true
    dirty = false
    var body = JSON.stringify(v)
    try { if (body.length < 60000 && navigator.sendBeacon && navigator.sendBeacon(d.send, body)) { tell(); return true } } catch (e) { /* some browsers refuse it */ }
    fetch(d.send, { method: 'POST', body: body, keepalive: body.length < 60000, credentials: 'omit' }).then(tell, function () { dirty = true })
    return true
  }
  function tell() { setTimeout(function () { try { window.top.postMessage({ modulyard: 'package' }, '*') } catch (e) { /* closed */ } }, 400) }
  function get(name) {
    error = '0'
    name = String(name)
    if (Object.prototype.hasOwnProperty.call(v, name)) return v[name]
    var many = /^(.*)\._count$/.exec(name)
    if (many) {
      var most = 0
      for (var k in v) if (k.indexOf(many[1] + '.') === 0) { var n = parseInt(k.slice(many[1].length + 1), 10); if (n >= most) most = n + 1 }
      return String(most)
    }
    if (/\._children$/.test(name)) return d.children[name] || ''
    if (name === 'cmi._version') return d.old ? '3.4' : '1.0'
    if (!d.old) error = '403'
    return ''
  }
  function set(name, value) {
    name = String(name)
    if (/\._(count|children)$/.test(name) || /^cmi\.(core\.)?(student|learner)_(id|name)$/.test(name)) { error = d.old ? '402' : '404'; return 'false' }
    error = '0'
    v[name] = String(value)
    dirty = true
    return 'true'
  }
  var words = { 0: 'No error', 402: 'Element cannot be set', 403: 'Element has no value yet', 404: 'Element is read only' }
  function start() { running = true; error = '0'; return 'true' }
  function end() { running = false; error = '0'; dirty = true; send(); return 'true' }
  function commit() { error = '0'; send(); return 'true' }
  function last() { return error }
  function word(code) { return words[code] || '' }
  window.__play = true
  if (d.old) window.API = { LMSInitialize: start, LMSFinish: end, LMSGetValue: get, LMSSetValue: set, LMSCommit: commit, LMSGetLastError: last, LMSGetErrorString: word, LMSGetDiagnostic: word }
  else window.API_1484_11 = { Initialize: start, Terminate: end, GetValue: get, SetValue: set, Commit: commit, GetLastError: last, GetErrorString: word, GetDiagnostic: word }
  setInterval(send, 20000)
  addEventListener('pagehide', send)
  document.addEventListener('visibilitychange', function () { if (document.visibilityState === 'hidden') send() })
})(__DATA__)
