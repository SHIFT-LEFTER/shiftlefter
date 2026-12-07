(ns shiftlefter.demo.fixture.regions
  "Two page families for the parametric-regions example (sl-5va3, example 08):
   pages whose URLs carry a value nobody types into a feature file.

   Register with `:regions`. Routes:

   - GET /playground/items             — a list of ten items, each a link
   - GET /playground/items/:id         — one item; its heading carries the id
   - GET /playground/docs              — the docs index, linking to the guide
   - GET /playground/docs/guide/intro  — a nested child page under /docs

   The item page is the fixture router's first `:name` route (handler.clj
   `match-path`): the handler reads `(:path-params req)`. The docs family is
   two literal routes — a region declared as `/playground/docs/*` covers both.
   No auth, no session state, no support matrix: these are example-facing
   pages, unlike the locator playground, which is instrument material."
  (:require [clojure.string :as str]
            [shiftlefter.demo.fixture.handler :as handler]
            [shiftlefter.demo.fixture.pages :as pages]))

(def item-ids
  "The items on the list page, in order — item N is the Nth link."
  (vec (range 1 11)))

(defn- esc
  "Escape text for HTML content (the id comes off the URL)."
  [s]
  (-> (str s)
      (str/replace "&" "&amp;")
      (str/replace "<" "&lt;")
      (str/replace ">" "&gt;")
      (str/replace "\"" "&quot;")))

(defn- page
  [title body]
  (str "<!DOCTYPE html>\n<html lang=\"en\">\n<head><meta charset=\"utf-8\"><title>"
       title "</title></head>\n<body>\n" body "\n</body>\n</html>"))

(defn- items-html []
  (page "Items"
        (str "<h1 data-testid=\"heading\">Items</h1>\n"
             "<ul data-testid=\"items\">\n"
             (apply str (for [id item-ids]
                          (str "  <li data-testid=\"item\"><a data-testid=\"link\" href=\"/playground/items/"
                               id "\">Item " id "</a></li>\n")))
             "</ul>")))

(defn- item-html [id]
  (page (esc (str "Item " id))
        (str "<h1 data-testid=\"heading\">Item " (esc id) "</h1>\n"
             "<p data-testid=\"body\">This is item " (esc id) ".</p>\n"
             "<a data-testid=\"back\" href=\"/playground/items\">All items</a>")))

(defn- docs-html []
  (page "Docs"
        (str "<h1 data-testid=\"heading\">Docs</h1>\n"
             "<p>Start with the <a data-testid=\"guide-link\" href=\"/playground/docs/guide/intro\">guide</a>.</p>")))

(defn- docs-intro-html []
  (page "Intro"
        (str "<h1 data-testid=\"heading\">Intro</h1>\n"
             "<p>The first page of the guide.</p>\n"
             "<a data-testid=\"index-link\" href=\"/playground/docs\">Docs index</a>")))

(defn- get-items [_req _session-atom _users _behaviors & _ctx]
  (handler/html-response 200 (items-html)))

(defn- get-item [req _session-atom _users _behaviors & _ctx]
  (handler/html-response 200 (item-html (get-in req [:path-params :id]))))

(defn- get-docs [_req _session-atom _users _behaviors & _ctx]
  (handler/html-response 200 (docs-html)))

(defn- get-docs-intro [_req _session-atom _users _behaviors & _ctx]
  (handler/html-response 200 (docs-intro-html)))

(pages/defpage :regions
  {:routes [["GET" "/playground/items" :get-items]
            ["GET" "/playground/items/:id" :get-item]
            ["GET" "/playground/docs" :get-docs]
            ["GET" "/playground/docs/guide/intro" :get-docs-intro]]
   :handlers {:get-items get-items
              :get-item get-item
              :get-docs get-docs
              :get-docs-intro get-docs-intro}})
