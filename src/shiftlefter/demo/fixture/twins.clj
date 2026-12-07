(ns shiftlefter.demo.fixture.twins
  "Two of everything (sl-jmks): the proof surface for a single-element step
   whose locator matches more than one element.

   GET /twins renders two `button.twin` (each writes which one was clicked
   into `#clicked`), two `input.twin-field`, two `p.twin-text` with
   different text, two `iframe.twin-frame`, and one `#lone` button whose
   locator matches exactly one element.

   GET /twins/carts (sl-xcrv, sl-ynav's page): a mini-cart in the header
   and the page cart, both `div.cart` with a `.total` and `.item`s — the
   mini-cart $10 with one item, the page cart $30 with three. An intent
   whose :root is `.cart` matches both. Register with `:twins`."
  (:require [shiftlefter.demo.fixture.handler :as handler]
            [shiftlefter.demo.fixture.pages :as pages]))

(def ^:private page-html
  (str "<!DOCTYPE html>\n<html lang=\"en\">\n<head><meta charset=\"utf-8\"><title>Twins</title></head>\n<body>\n"
       "  <h1 id=\"heading\">Twins</h1>\n"
       "  <button class=\"twin\" type=\"button\" onclick=\"document.getElementById('clicked').textContent='first'\">Twin</button>\n"
       "  <button class=\"twin\" type=\"button\" onclick=\"document.getElementById('clicked').textContent='second'\">Twin</button>\n"
       "  <p>Clicked: <output id=\"clicked\">none</output></p>\n"
       "  <input class=\"twin-field\" type=\"text\" value=\"one\">\n"
       "  <input class=\"twin-field\" type=\"text\" value=\"two\">\n"
       "  <p class=\"twin-text\">First twin text</p>\n"
       "  <p class=\"twin-text\">Second twin text</p>\n"
       "  <iframe class=\"twin-frame\" srcdoc=\"<p>frame one</p>\" width=\"100\" height=\"40\"></iframe>\n"
       "  <iframe class=\"twin-frame\" srcdoc=\"<p>frame two</p>\" width=\"100\" height=\"40\"></iframe>\n"
       "  <button id=\"lone\" type=\"button\" onclick=\"document.getElementById('clicked').textContent='lone'\">Lone</button>\n"
       "</body>\n</html>\n"))

(def ^:private carts-html
  (str "<!DOCTYPE html>\n<html lang=\"en\">\n<head><meta charset=\"utf-8\"><title>Carts</title></head>\n<body>\n"
       "  <header><div class=\"cart mini\"><span class=\"total\">$10</span>"
       "<ul><li class=\"item\">Pen</li></ul></div></header>\n"
       "  <main class=\"page\"><h1>Your cart</h1><div class=\"cart\"><span class=\"total\">$30</span>"
       "<ul><li class=\"item\">Pen</li><li class=\"item\">Ink</li><li class=\"item\">Pad</li></ul></div></main>\n"
       "</body>\n</html>\n"))

(pages/defpage :twins
  {:routes [["GET" "/twins" :get-twins]
            ["GET" "/twins/carts" :get-carts]]
   :handlers {:get-twins (fn [_req _session-atom _users _behaviors & _ctx]
                           (handler/html-response 200 page-html))
              :get-carts (fn [_req _session-atom _users _behaviors & _ctx]
                           (handler/html-response 200 carts-html))}})
