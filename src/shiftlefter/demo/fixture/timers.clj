(ns shiftlefter.demo.fixture.timers
  "A page whose events fire from a timer, after the click that armed them
   has returned (sl-fgh0): the proof surface for reads the Playwright Java
   client answers from its own memory until some call reaches the driver.

   GET /timers renders a heading, an `#alert-later` button and a `#status`
   readout. 400 ms after the click, the page calls `alert('Later!')`; once
   the alert is handled (accepted or dismissed) the readout says `alerted`.
   So a `should see an alert` issued the instant the click returns has to
   wait, and a page read after the alert proves the page is usable again.

   Windows (sl-zpau): `#open-popup` opens `/timers/popup/N` at once (N
   counts up per click, so two clicks give three windows whose order is
   observable); `#open-later` opens `/timers/popup/later` 400 ms after the
   click (a window the client learns of only inside a driver call). GET
   /timers/popup/:n renders the heading `Popup N`, a `#close` button that
   closes its own window, and an `#alert-later` button that raises
   `alert('From the popup')` in that window 300 ms after the click
   (sl-dopi). `#guard-leave` arms a `beforeunload` handler that asks before
   the page is left (the click is also the user activation Chrome needs
   before it shows that dialog; sl-hlvv, Tower's C1). Script only; no
   session, no support matrix.
   Register with `:timers`."
  (:require [shiftlefter.demo.fixture.handler :as handler]
            [shiftlefter.demo.fixture.pages :as pages]))

(def ^:private page-html
  (str "<!DOCTYPE html>\n<html lang=\"en\">\n<head><meta charset=\"utf-8\"><title>Timers</title></head>\n<body>\n"
       "  <h1 id=\"heading\" data-testid=\"heading\">Timers</h1>\n"
       "  <button id=\"alert-later\" data-testid=\"alert-later\" type=\"button\">Alert later</button>\n"
       "  <button id=\"open-popup\" data-testid=\"open-popup\" type=\"button\">Open a popup</button>\n"
       "  <button id=\"open-later\" data-testid=\"open-later\" type=\"button\">Open a popup later</button>\n"
       "  <button id=\"guard-leave\" data-testid=\"guard-leave\" type=\"button\">Ask before leaving</button>\n"
       "  <p>Status: <output id=\"status\" data-testid=\"status\">idle</output></p>\n"
       "  <script>\n"
       "    var popups = 0;\n"
       "    document.getElementById('alert-later').addEventListener('click', function () {\n"
       "      document.getElementById('status').textContent = 'armed';\n"
       "      setTimeout(function () {\n"
       "        alert('Later!');\n"
       "        document.getElementById('status').textContent = 'alerted';\n"
       "      }, 400);\n"
       "    });\n"
       "    document.getElementById('open-popup').addEventListener('click', function () {\n"
       "      popups += 1;\n"
       "      window.open('/timers/popup/' + popups);\n"
       "      document.getElementById('status').textContent = 'opened ' + popups;\n"
       "    });\n"
       "    document.getElementById('open-later').addEventListener('click', function () {\n"
       "      setTimeout(function () { window.open('/timers/popup/later'); }, 400);\n"
       "    });\n"
       "    document.getElementById('guard-leave').addEventListener('click', function () {\n"
       "      window.addEventListener('beforeunload', function (e) { e.preventDefault(); e.returnValue = ''; });\n"
       "      document.getElementById('status').textContent = 'guarded';\n"
       "    });\n"
       "  </script>\n"
       "</body>\n</html>\n"))

(defn- popup-html [n]
  (str "<!DOCTYPE html>\n<html lang=\"en\"><head><meta charset=\"utf-8\"><title>Popup " n "</title></head>\n<body>\n"
       "  <h1 id=\"heading\" data-testid=\"heading\">Popup " n "</h1>\n"
       "  <button id=\"close\" data-testid=\"close\" type=\"button\" onclick=\"window.close()\">Close this window</button>\n"
       ;; sl-dopi: an alert raised in THIS window, 300 ms after the click —
       ;; for the errata pin on which window's alert a step sees.
       "  <button id=\"alert-later\" data-testid=\"alert-later\" type=\"button\" onclick=\"setTimeout(function () { alert('From the popup'); }, 300)\">Alert later</button>\n"
       "</body>\n</html>\n"))

(defn- popup-name
  "The popup's name off the path, kept to what can be shown as-is."
  [req]
  (let [n (str (get-in req [:path-params :n]))]
    (if (re-matches #"[A-Za-z0-9]+" n) n "?")))

(pages/defpage :timers
  {:routes [["GET" "/timers" :get-timers]
            ["GET" "/timers/popup/:n" :get-popup]]
   :handlers {:get-timers (fn [_req _session-atom _users _behaviors & _ctx]
                            (handler/html-response 200 page-html))
              :get-popup (fn [req _session-atom _users _behaviors & _ctx]
                           (handler/html-response 200 (popup-html (popup-name req))))}})
