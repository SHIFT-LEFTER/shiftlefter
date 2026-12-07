(ns shiftlefter.demo.fixture.keys
  "Keyboard page for the fixture server (sl-oyyy): the proof surface for
   `presses` reaching the page when nothing is focused, and the focused
   control when something is.

   GET /keys renders one input (`#field`, data-testid `field`) and a
   `#last-key` readout. A document-level keydown handler writes every key
   it sees as `document:<key>`; the input's own keydown handler writes
   `field:<key>` and stops propagation. So a press with nothing focused
   shows `document:…`, and a press after the input was clicked shows
   `field:…` — the same two readings on both backends. Register with
   `:keys` in a test's `:pages` config."
  (:require [shiftlefter.demo.fixture.handler :as handler]
            [shiftlefter.demo.fixture.pages :as pages]))

(def ^:private page-html
  (str "<!DOCTYPE html>\n<html lang=\"en\">\n<head><meta charset=\"utf-8\"><title>Keys</title></head>\n<body>\n"
       "  <h1>Keys</h1>\n"
       "  <p>Last key: <output id=\"last-key\" data-testid=\"last-key\">none</output></p>\n"
       "  <label for=\"field\">Field</label>\n"
       "  <input id=\"field\" name=\"field\" type=\"text\" data-testid=\"field\">\n"
       "  <script>\n"
       "    (function () {\n"
       "      var out = document.getElementById('last-key');\n"
       "      document.addEventListener('keydown', function (e) { out.textContent = 'document:' + e.key; });\n"
       "      document.getElementById('field').addEventListener('keydown', function (e) {\n"
       "        out.textContent = 'field:' + e.key; e.stopPropagation(); });\n"
       "    })();\n"
       "  </script>\n"
       "</body>\n</html>\n"))

(pages/defpage :keys
  {:routes [["GET" "/keys" :get-keys]]
   :handlers {:get-keys (fn [_req _session-atom _users _behaviors & _ctx]
                          (handler/html-response 200 page-html))}})
