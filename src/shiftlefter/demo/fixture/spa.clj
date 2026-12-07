(ns shiftlefter.demo.fixture.spa
  "A single-page-app page for the fixture server (sl-rl57): the proof
   surface for capturing from the page address after the address moves
   without a load.

   GET /spa renders a heading and a `#publish` button. 400 ms after the
   click the page `history.pushState`s to
   `/spa/article/bob's-first-post?tab=comments&lang=en%20gb&flag&empty=#top`
   and rewrites the heading — the address moves AFTER the click returned,
   the way a framework router moves it, so a capture issued at once has to
   wait. The slug carries an apostrophe on purpose (Conduit's slugs do):
   the raw path must round-trip through `opens the browser to {path}`.
   GET /spa/article/:slug serves the article page naming the slug, so a
   navigation to a captured path lands on a 200. Script only; no session,
   no support matrix. Register with `:spa`."
  (:require [clojure.string :as str]
            [shiftlefter.demo.fixture.handler :as handler]
            [shiftlefter.demo.fixture.pages :as pages]))

(def destination
  "Where the publish click moves the address to (path, query and fragment)."
  "/spa/article/bob's-first-post?tab=comments&lang=en%20gb&flag&empty=#top")

(defn- esc
  "Escape text for HTML content (the slug comes off the URL)."
  [s]
  (-> (str s)
      (str/replace "&" "&amp;")
      (str/replace "<" "&lt;")
      (str/replace ">" "&gt;")
      (str/replace "\"" "&quot;")))

(defn- page [title body]
  (str "<!DOCTYPE html>\n<html lang=\"en\">\n<head><meta charset=\"utf-8\"><title>"
       title "</title></head>\n<body>\n" body "\n</body>\n</html>\n"))

(def ^:private home-html
  (page "SPA"
        (str "  <h1 id=\"heading\" data-testid=\"heading\">Editor</h1>\n"
             "  <button id=\"publish\" data-testid=\"publish\" type=\"button\">Publish</button>\n"
             "  <script>\n"
             "    document.getElementById('publish').addEventListener('click', function () {\n"
             "      setTimeout(function () {\n"
             "        history.pushState(null, '', \"" destination "\");\n"
             "        document.getElementById('heading').textContent = 'Published';\n"
             "      }, 400);\n"
             "    });\n"
             "  </script>")))

(defn- article-html [slug]
  (page (esc (str "Article " slug))
        (str "  <h1 id=\"heading\" data-testid=\"heading\">Article: " (esc slug) "</h1>\n"
             "  <a id=\"back\" href=\"/spa\">Editor</a>")))

(pages/defpage :spa
  {:routes [["GET" "/spa" :get-home]
            ["GET" "/spa/article/:slug" :get-article]]
   :handlers {:get-home (fn [_req _session-atom _users _behaviors & _ctx]
                          (handler/html-response 200 home-html))
              :get-article (fn [req _session-atom _users _behaviors & _ctx]
                             (handler/html-response
                              200 (article-html (get-in req [:path-params :slug]))))}})
