// Puts the booking page into any website: <script src=".../booking-widget.js" data-page="..." async></script>
(function () {
  var script = document.currentScript
  var page = script && script.getAttribute('data-page')
  if (!page) return
  var home = new URL(script.src).origin
  var frame = document.createElement('iframe')
  frame.src = home + '/open/bookings/page/' + encodeURIComponent(page)
  frame.title = script.getAttribute('data-title') || 'Book'
  frame.style.cssText = 'display:block;width:100%;min-height:480px;border:0'
  script.parentNode.insertBefore(frame, script.nextSibling)
  addEventListener('message', function (event) {
    if (event.origin !== home || event.source !== frame.contentWindow || !event.data) return
    var height = Number(event.data.bookingHeight)
    if (height > 0 && height < 20000) frame.style.height = height + 'px'
  })
})()
