(ns shiftlefter.demo.fixture.forms
  "Prefilled-field page for the fixture server (sl-cjpk): the proof surface
   for `fills` (replace) versus `types … into` (append) on both backends.

   GET /forms renders four fields, each already holding text:

   - `#plain`    — a plain `<input>`, value \"old value\"
   - `#notes`    — a `<textarea>`, text \"old notes\"
   - `#sticky`   — a controlled input: a script restores \"sticky\" whenever
                   an input event leaves it empty (the React-style field
                   that puts its value back after the WebDriver key-press
                   clear, and so exercises the Element Clear that follows)
   - `#editable` — a `contenteditable` div, text \"old text\"

   Every field carries a `data-testid` of the same name. Register with
   `:forms` in a test's `:pages` config."
  (:require [shiftlefter.demo.fixture.handler :as handler]
            [shiftlefter.demo.fixture.pages :as pages]))

(def ^:private page-html
  (str "<!DOCTYPE html>\n<html lang=\"en\">\n<head><meta charset=\"utf-8\"><title>Prefilled fields</title></head>\n<body>\n"
       "  <h1>Prefilled fields</h1>\n"
       "  <form id=\"prefilled\">\n"
       "    <div><label for=\"plain\">Plain</label>\n"
       "      <input id=\"plain\" name=\"plain\" type=\"text\" value=\"old value\" data-testid=\"plain\"></div>\n"
       "    <div><label for=\"notes\">Notes</label>\n"
       "      <textarea id=\"notes\" name=\"notes\" data-testid=\"notes\">old notes</textarea></div>\n"
       "    <div><label for=\"sticky\">Sticky</label>\n"
       "      <input id=\"sticky\" name=\"sticky\" type=\"text\" value=\"sticky\" data-testid=\"sticky\"></div>\n"
       "    <div><label id=\"editable-label\">Editable</label>\n"
       "      <div id=\"editable\" contenteditable=\"true\" aria-labelledby=\"editable-label\" data-testid=\"editable\">old text</div></div>\n"
       "  </form>\n"
       "  <script>\n"
       "    // A controlled field: whenever an input event leaves it empty, the\n"
       "    // framework-style handler puts the stored value back. A bare\n"
       "    // Element Clear therefore does not empty it; a user's select-all +\n"
       "    // Backspace followed by typing does, because the typed text arrives\n"
       "    // before the field is observed again.\n"
       "    (function () {\n"
       "      var el = document.getElementById('sticky');\n"
       "      el.addEventListener('input', function () {\n"
       "        if (el.value === '') { el.value = 'sticky'; }\n"
       "      });\n"
       "    })();\n"
       "  </script>\n"
       "</body>\n</html>\n"))

(pages/defpage :forms
  {:routes [["GET" "/forms" :get-forms]]
   :handlers {:get-forms (fn [_req _session-atom _users _behaviors & _ctx]
                           (handler/html-response 200 page-html))}})
