// Puts a chat button on any website: <script src=".../chat-widget.js" data-company="..." async></script>
(function () {
  var script = document.currentScript
  var company = script && script.getAttribute('data-company')
  if (!company) return
  var home = new URL(script.src).origin
  var title = script.getAttribute('data-title') || 'Chat with us'
  var color = script.getAttribute('data-color') || '#0051c3'
  var button = document.createElement('button')
  button.type = 'button'
  button.textContent = title
  button.setAttribute('aria-expanded', 'false')
  button.style.cssText = 'position:fixed;right:16px;bottom:16px;z-index:2147483000;min-height:48px;padding:0 20px;border:0;border-radius:24px;color:#fff;font:600 15px system-ui,sans-serif;cursor:pointer;box-shadow:0 4px 16px rgba(0,0,0,.2)'
  button.style.background = color
  var frame = null
  function show(open) {
    if (open && !frame) {
      frame = document.createElement('iframe')
      frame.src = home + '/help/chat/' + encodeURIComponent(company) + '?page=' + encodeURIComponent(location.origin + location.pathname)
      frame.title = title
      frame.style.cssText = 'position:fixed;right:16px;bottom:76px;z-index:2147483000;width:min(380px,calc(100vw - 32px));height:min(560px,calc(100vh - 100px));border:0;border-radius:16px;background:#fff;box-shadow:0 8px 32px rgba(0,0,0,.25)'
      document.body.appendChild(frame)
    } else if (frame) {
      // Taken away, not hidden: a hidden window would go on saying that the customer is there.
      frame.remove()
      frame = null
    }
    button.textContent = open ? 'Close' : title
    button.setAttribute('aria-expanded', String(open))
  }
  button.addEventListener('click', function () { show(!frame) })
  document.body.appendChild(button)
})()
