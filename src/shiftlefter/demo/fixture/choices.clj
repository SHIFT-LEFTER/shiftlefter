(ns shiftlefter.demo.fixture.choices
  "One <select> whose options catch a loose match (sl-urgg): the proof
   surface for `selects X from Y` meaning the same option on both backends.

   GET /choices renders `#colour` with, in order: \"Dark Red\" before
   \"Red\" (a contains() match would take the first), an option whose
   value (`blue`) differs from its label (`Blue`), one whose source text
   carries extra whitespace (label \"Green tea\"), one with a `label`
   attribute that differs from its text, and two options that share the
   label \"Twin\" (value `twin-1`, then `twin-2`). Register with
   `:choices`."
  (:require [shiftlefter.demo.fixture.handler :as handler]
            [shiftlefter.demo.fixture.pages :as pages]))

(def ^:private page-html
  (str "<!DOCTYPE html>\n<html lang=\"en\">\n<head><meta charset=\"utf-8\"><title>Choices</title></head>\n<body>\n"
       "  <h1 id=\"heading\">Choices</h1>\n"
       "  <select id=\"colour\">\n"
       "    <option value=\"none\">Pick one</option>\n"
       "    <option value=\"dark-red\">Dark Red</option>\n"
       "    <option value=\"red\">Red</option>\n"
       "    <option value=\"blue\">Blue</option>\n"
       "    <option value=\"green-tea\">  Green\n      tea  </option>\n"
       "    <option value=\"teal\" label=\"Teal\">Blue-green</option>\n"
       "    <option value=\"twin-1\">Twin</option>\n"
       "    <option value=\"twin-2\">Twin</option>\n"
       "  </select>\n"
       "</body>\n</html>\n"))

(pages/defpage :choices
  {:routes [["GET" "/choices" :get-choices]]
   :handlers {:get-choices (fn [_req _session-atom _users _behaviors & _ctx]
                             (handler/html-response 200 page-html))}})
