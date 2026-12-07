(ns shiftlefter.demo.fixture.playground.wild
  "THE WILD page (sl-73wa § 4): DOM shapes seen in real applications that
   ShiftLefter declares UNSUPPORTED (or PLANNED), each exhibited and
   annotated. This bead exhibits them; supporting any of them is out of scope.

   Served at /playground/wild, with /playground/wild/frame (the iframe's
   content) and /playground/wild/twin (the same-locator-different-page pair).
   The only page in the playground with inline JavaScript: shadow roots, the
   virtualized list, the hover-only control and the canvas need it."
  (:require [shiftlefter.demo.fixture.playground.common :as c]))

(defn- wild-case [slug strategy support ref binding note]
  {:case (str "wild." slug) :page :wild :element (str "wild." slug)
   :strategy strategy :support support :ref ref :binding binding :note note})

(def cases
  (c/check-cases!
   [(wild-case "shadow-open" :shadow-dom :unsupported nil {:testid "wild.shadowOpen"}
               "Control inside an OPEN shadow root. CSS/XPath from the document do not cross the boundary on WebDriver; Playwright's locators pierce open roots, so one backend may find it — unpromised either way.")
    (wild-case "shadow-closed" :shadow-dom :unsupported nil {:testid "wild.shadowClosed"}
               "Control inside a CLOSED shadow root: unreachable from the document on every backend.")
    (wild-case "iframe" :iframe :unsupported nil {:testid "wild.inFrame"}
               "Control inside a same-origin <iframe>. The browser protocol can switch frames; intent addresses cannot say which frame, so no binding reaches it.")
    (wild-case "canvas" :canvas :unsupported nil {:xpath "//canvas//*[normalize-space(.)='Pay']"}
               "A button DRAWN on a canvas: there is no element to locate at all.")
    (wild-case "virtualized" :virtualized :unsupported nil {:testid "wild.item-500"}
               "Item 500 of a windowed list: it exists in the DOM only while scrolled into the window and is re-created on every scroll.")
    (wild-case "hover-only" :hover-only :unsupported nil {:testid "wild.menu-signout"}
               "A menu item created on mouseenter and removed on mouseleave: absent until hovered.")
    (wild-case "text-only" :text-only :planned "sl-l8d" {:xpath "//div[@class='toolbar']/div[normalize-space(.)='Continue']"}
               "A div among divs with no attributes at all; the text is the only handle. A :text binding kind (sl-l8d) would name it; today only XPath text() reaches it.")
    (wild-case "cross-page" :cross-page :unsupported nil {:testid "pay"}
               "[data-testid='pay'] is 'Pay order' here and 'Pay invoice' on /playground/wild/twin. A raw binding has no page; ShiftLefter's answer is the intent with its :location, never the bare selector.")]))

(def ^:private script
  "<script>
(function () {
  var o = document.getElementById('shadow-open-host');
  o.attachShadow({mode: 'open'}).innerHTML =
    '<button data-testid=\"wild.shadowOpen\" data-sl-element=\"wild.shadow-open\">Inside open shadow</button>';
  var c = document.getElementById('shadow-closed-host');
  c.attachShadow({mode: 'closed'}).innerHTML =
    '<button data-testid=\"wild.shadowClosed\" data-sl-element=\"wild.shadow-closed\">Inside closed shadow</button>';

  var canvas = document.getElementById('canvas-control');
  var ctx = canvas.getContext('2d');
  ctx.fillStyle = '#336'; ctx.fillRect(10, 10, 120, 40);
  ctx.fillStyle = '#fff'; ctx.font = '16px sans-serif'; ctx.fillText('Pay', 55, 36);

  // windowed list: 1000 items, ~12 rendered, re-rendered on every scroll
  var list = document.getElementById('virtual-list');
  var inner = document.getElementById('virtual-inner');
  var H = 20, N = 1000;
  inner.style.height = (N * H) + 'px';
  function render() {
    var first = Math.floor(list.scrollTop / H), last = Math.min(N, first + 12);
    inner.innerHTML = '';
    for (var i = first; i < last; i++) {
      var d = document.createElement('div');
      d.style.position = 'absolute'; d.style.top = (i * H) + 'px'; d.style.height = H + 'px';
      d.setAttribute('data-testid', 'wild.item-' + i);
      if (i === 500) d.setAttribute('data-sl-element', 'wild.virtualized');
      d.textContent = 'Item ' + i;
      inner.appendChild(d);
    }
  }
  list.addEventListener('scroll', render); render();

  var menu = document.getElementById('hover-menu');
  menu.addEventListener('mouseenter', function () {
    var a = document.createElement('a');
    a.href = '#'; a.setAttribute('data-testid', 'wild.menu-signout'); a.setAttribute('data-sl-element', 'wild.hover-only');
    a.textContent = 'Sign out'; a.id = 'hover-item'; menu.appendChild(a);
  });
  menu.addEventListener('mouseleave', function () {
    var a = document.getElementById('hover-item'); if (a) a.remove();
  });
})();
</script>")

(defn html []
  (c/page-shell
   {:title "The wild"
    :cases cases
    :body (str
           "<p>Shapes from real applications that ShiftLefter does not reach. Exhibited, annotated, not supported.</p>\n"
           (c/el "div" {:class "sl-kind" :data-sl-kind "shadow-open"} (c/el "p" {:class "sl-note"} "open shadow root") (c/el "div" {:id "shadow-open-host"} ""))
           (c/el "div" {:class "sl-kind" :data-sl-kind "shadow-closed"} (c/el "p" {:class "sl-note"} "closed shadow root") (c/el "div" {:id "shadow-closed-host"} ""))
           (c/el "div" {:class "sl-kind" :data-sl-kind "iframe"} (c/el "p" {:class "sl-note"} "same-origin iframe")
                 (c/el "iframe" {:src "/playground/wild/frame" :title "Payment frame" :width "300" :height "80"} ""))
           (c/el "div" {:class "sl-kind" :data-sl-kind "canvas"} (c/el "p" {:class "sl-note"} "canvas-drawn control")
                 (c/el "canvas" (merge {:id "canvas-control" :width "200" :height "60"} (c/tagged "wild.canvas")) ""))
           (c/el "div" {:class "sl-kind" :data-sl-kind "virtualized"} (c/el "p" {:class "sl-note"} "windowed list of 1000 items")
                 (c/el "div" {:id "virtual-list" :style "height:120px;overflow:auto;position:relative;border:1px solid #999"}
                       (c/el "div" {:id "virtual-inner" :style "position:relative"} "")))
           (c/el "div" {:class "sl-kind" :data-sl-kind "hover-only"} (c/el "p" {:class "sl-note"} "menu item that exists only while hovered")
                 (c/el "div" {:id "hover-menu" :data-testid "wild.menu" :style "display:inline-block;padding:8px;border:1px solid #999"} "Account"))
           (c/el "div" {:class "sl-kind" :data-sl-kind "text-only"} (c/el "p" {:class "sl-note"} "text is the only handle")
                 (c/el "div" {:class "toolbar"} (c/el "div" {} "Cancel") (c/el "div" (c/tagged "wild.text-only") "Continue") (c/el "div" {} "Help")))
           (c/el "div" {:class "sl-kind" :data-sl-kind "cross-page"} (c/el "p" {:class "sl-note"} "same locator, different page: see /playground/wild/twin")
                 (c/el "button" (merge {:data-testid "pay" :type "button"} (c/tagged "wild.cross-page" "button" "Pay order")) "Pay order"))
           script)}))

(defn frame-html []
  (str "<!DOCTYPE html>\n<html lang=\"en\"><head><meta charset=\"utf-8\"><title>Payment frame</title></head><body>"
       (c/el "button" (merge {:type "button" :data-testid "wild.inFrame"} (c/tagged "wild.iframe" "button" "Pay inside frame")) "Pay inside frame")
       "</body></html>"))

(defn twin-html []
  (str "<!DOCTYPE html>\n<html lang=\"en\"><head><meta charset=\"utf-8\"><title>The wild — twin</title></head><body>"
       "<p>The twin of /playground/wild: the same <code>[data-testid='pay']</code> means something else here.</p>"
       (c/el "button" (merge {:data-testid "pay" :type "button"} (c/tagged "wild.cross-page-twin" "button" "Pay invoice")) "Pay invoice")
       "</body></html>"))
