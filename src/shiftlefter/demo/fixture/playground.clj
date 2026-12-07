(ns shiftlefter.demo.fixture.playground
  "Locator playground (sl-73wa): fixture pages in the bundled fixture server
   exercising every locator kind, element kind and nesting level, plus a
   declared-unsupported WILD page, with a machine-readable support matrix.

   Register with `:playground`. Routes:

   - GET /playground              — index
   - GET /playground/locators     — the same two controls by every strategy; `?change=` dial
   - GET /playground/elements     — one of every control kind with its expected identity
   - GET /playground/nesting      — parent-anchored beside self-rooted, two levels + one incidental third
   - GET /playground/wild         — exhibited, unsupported (+ /wild/frame, /wild/twin)
   - GET /playground/matrix.edn   — every case, as data (the same data that renders the rows)

   Vocabulary, case schema and the data-sl-* rule: `playground.common`.
   The glossary for the nesting page: test/fixtures/playground/intents/.
   Consumers: sl-w4eq (nested indexing), sl-37b2 (identity kinds), the live
   browser tests, SIEVE evidence tests, the LOCATORS.md evidence table.
   Instrument material: nothing here is demo- or example-facing."
  (:require [shiftlefter.demo.fixture.handler :as handler]
            [shiftlefter.demo.fixture.pages :as pages]
            [shiftlefter.demo.fixture.playground.common :as c]
            [shiftlefter.demo.fixture.playground.elements :as elements]
            [shiftlefter.demo.fixture.playground.locators :as locators]
            [shiftlefter.demo.fixture.playground.nesting :as nesting]
            [shiftlefter.demo.fixture.playground.wild :as wild]))

(def cases
  "Every case on every page, slugs unique site-wide."
  (c/check-cases! (vec (concat locators/cases elements/cases nesting/cases wild/cases))))

(def matrix
  "The machine-readable matrix served at /playground/matrix.edn."
  {:vocabulary {:support {:supported   "promised and asserted by the gated self-check"
                          :planned     "a named bead (:ref) will promise it; exhibited with today's workaround; never asserted"
                          :unsupported "we say it does not work; exhibited only"
                          :incidental  "may resolve by accident of the implementation; unpromised, unblocked, unasserted"}
                :strategies c/strategies
                :changes c/changes
                :rule "data-sl-* is verification metadata; nothing may locate by it"}
   :pages c/pages
   :cases (mapv #(dissoc % :role :name) cases)})

(defn- index-html []
  (c/page-shell
   {:title "Locator playground"
    :cases cases
    :body (str "<p>Fixture pages for exercising ShiftLefter's locator logic (sl-73wa). Each page ends with its support matrix; the whole matrix is below and at <a href=\"/playground/matrix.edn\">matrix.edn</a>.</p>"
               "<ul>"
               (apply str (for [[k path] (sort-by key c/pages)] (str "<li><a href=\"" path "\">" (name k) "</a></li>")))
               "</ul>")}))

(defn- get-index [_req _session-atom _users _behaviors & _ctx]
  (handler/html-response 200 (index-html)))

(defn- get-locators [req _session-atom _users _behaviors & _ctx]
  (if-let [change (locators/parse-change (:query-string req))]
    (handler/html-response 200 (locators/html change))
    (handler/html-response 400 (str "<h1>400</h1><p>unknown change; one of "
                                    (c/esc (pr-str (mapv name c/changes))) "</p>"))))

(defn- get-elements [_req _session-atom _users _behaviors & _ctx]
  (handler/html-response 200 (elements/html)))

(defn- get-nesting [_req session-atom _users _behaviors & _ctx]
  (handler/html-response 200 (nesting/html (nesting/next-note-count! session-atom))))

(defn- get-wild [_req _session-atom _users _behaviors & _ctx]
  (handler/html-response 200 (wild/html)))

(defn- get-wild-frame [_req _session-atom _users _behaviors & _ctx]
  (handler/html-response 200 (wild/frame-html)))

(defn- get-wild-twin [_req _session-atom _users _behaviors & _ctx]
  (handler/html-response 200 (wild/twin-html)))

(defn- get-matrix [_req _session-atom _users _behaviors & _ctx]
  {:status 200
   :headers {"Content-Type" "application/edn"}
   :body (pr-str matrix)})

(pages/defpage :playground
  {:routes [["GET" "/playground" :get-index]
            ["GET" "/playground/locators" :get-locators]
            ["GET" "/playground/elements" :get-elements]
            ["GET" "/playground/nesting" :get-nesting]
            ["GET" "/playground/wild" :get-wild]
            ["GET" "/playground/wild/frame" :get-wild-frame]
            ["GET" "/playground/wild/twin" :get-wild-twin]
            ["GET" "/playground/matrix.edn" :get-matrix]]
   :handlers {:get-index get-index
              :get-locators get-locators
              :get-elements get-elements
              :get-nesting get-nesting
              :get-wild get-wild
              :get-wild-frame get-wild-frame
              :get-wild-twin get-wild-twin
              :get-matrix get-matrix}})
