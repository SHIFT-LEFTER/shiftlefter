(ns shiftlefter.demo.fixture.playground.common
  "Shared vocabulary and HTML helpers for the locator playground (sl-73wa).

   A playground page is two things: MARKUP that exhibits controls, and a
   MATRIX that says, per case, what ShiftLefter promises about reaching them.
   Both are rendered from the same case data (`matrix-table` here,
   `/playground/matrix.edn` in the parent ns), so the HTML and the EDN cannot
   drift apart — a test asserts they agree.

   ## Vocabulary (closed; Chair-ratified 2026-10-22)

   `data-sl-support`:
   - `supported`   — promised and asserted by the gated self-check.
   - `planned`     — a named bead (`data-sl-ref`) will promise it; exhibited
                     with today's workaround binding so the page still
                     resolves; never asserted.
   - `unsupported` — we say it does not work; exhibited only.
   - `incidental`  — may resolve today by accident of the implementation;
                     outside the contract; never asserted, never blocked, no
                     bug if it stops working. (Depth beyond two collection
                     levels is the canonical case — \"we don't care and we
                     don't try and support anything higher.\")

   `data-sl-strategy` names the locator strategy a case exercises (the
   docs/LOCATORS.md rankings plus the WILD kinds). `data-sl-case` is the
   case's unique slug; `data-sl-element` tags the DOM element a case is
   expected to reach; `data-sl-role` / `data-sl-name` carry the EXPECTED
   computed accessibility identity of a tagged element (sl-37b2's kinds
   table), absent when the element has none.

   RULE: `data-sl-*` is verification metadata. Nothing — no test, example or
   doc — may LOCATE by it. The self-check resolves a case by the case's own
   binding and only then reads `data-sl-element` off what it found.

   ## Case schema

   {:case     \"locators.submit.testid\"   ; unique slug
    :page     :locators                   ; :locators :elements :nesting :wild
    :element  \"locators.submit\"          ; data-sl-element the case reaches
    :strategy :testid
    :support  :supported
    :ref      \"sl-l8d\"                   ; bead id when planned/unsupported/incidental; may be nil
    :binding  {:testid \"checkout.submitOrder\"}   ; raw :web binding, OR
    :address  \"UserManagement.accounts[1].username\" ; an intent address
    :count    1                           ; expected element-count (binding cases; default 1)
    :expect   {:text \"alice\"} | {:count 3} | {:count-in #{2 3 5}} ; address cases
    :survives #{:reskin :copy :i18n :restructure :rename} ; locators page only
    :note     \"…\"}"
  (:require [clojure.string :as str]))

(def support-values
  "Closed set; see the ns docstring."
  #{:supported :planned :unsupported :incidental})

(def strategies
  "Closed set of locator strategies a case may exercise."
  #{:testid :role-name :label :id :text :css-attr :css-class :structural :xpath
    :address
    :shadow-dom :iframe :canvas :virtualized :hover-only :text-only :cross-page})

(def pages
  "The playground's pages and their routes."
  {:locators "/playground/locators"
   :elements "/playground/elements"
   :nesting  "/playground/nesting"
   :wild     "/playground/wild"})

(def changes
  "The `?change=` dial of the locators page: the docs/LOCATORS.md \"what
   survives what\" rows, applied to the same markup."
  [:none :reskin :copy :i18n :restructure :rename])

;; -----------------------------------------------------------------------------
;; Validation (used by the unit test and at registration time)
;; -----------------------------------------------------------------------------

(defn case-problems
  "Nil when the case is well-formed, else a vector of human-readable problems."
  [{:keys [case page element strategy support ref binding address] :as c}]
  (let [p (cond-> []
            (not (string? case))                    (conj "no :case slug")
            (not (contains? pages page))            (conj "unknown :page")
            (not (string? element))                 (conj "no :element slug")
            (not (contains? strategies strategy))   (conj "unknown :strategy")
            (not (contains? support-values support)) (conj "unknown :support")
            (= (some? binding) (some? address))     (conj "exactly one of :binding / :address")
            (and (= support :planned) (not (and (string? ref) (str/starts-with? ref "sl-"))))
            (conj "planned needs a bead :ref")
            (and ref (not (string? ref)))           (conj ":ref must be a string")
            (not (string? (:note c)))               (conj "no :note"))]
    (when (seq p) p)))

(defn check-cases!
  "Throw at registration if any case is malformed; returns cases."
  [cases]
  (let [bad (keep (fn [c] (when-let [p (case-problems c)] [(:case c) p])) cases)
        slugs (map :case cases)
        dupes (->> slugs frequencies (filter #(> (val %) 1)) (map key))]
    (when (seq bad) (throw (ex-info "malformed playground cases" {:cases (vec bad)})))
    (when (seq dupes) (throw (ex-info "duplicate playground case slugs" {:slugs (vec dupes)})))
    cases))

;; -----------------------------------------------------------------------------
;; HTML helpers
;; -----------------------------------------------------------------------------

(defn esc
  "Escape text for HTML content and double-quoted attribute values."
  [s]
  (-> (str s)
      (str/replace "&" "&amp;")
      (str/replace "<" "&lt;")
      (str/replace ">" "&gt;")
      (str/replace "\"" "&quot;")))

(defn attrs
  "Render an attribute map to a string; nil values are omitted, true renders
   the bare attribute."
  [m]
  (->> m
       (keep (fn [[k v]]
               (cond
                 (nil? v) nil
                 (true? v) (name k)
                 :else (str (name k) "=\"" (esc v) "\""))))
       (str/join " ")))

(defn tagged
  "Attribute map that tags an element for verification: data-sl-element plus
   the optional expected identity."
  ([slug] (tagged slug nil nil))
  ([slug role name]
   (cond-> {:data-sl-element slug}
     role (assoc :data-sl-role role)
     name (assoc :data-sl-name name))))

(defn el
  "`(el \"button\" {:id \"x\"} \"Text\")` → `<button id=\"x\">Text</button>`;
   body nil renders a void element."
  [tag attr-map & body]
  (let [a (attrs attr-map)
        open (str "<" tag (when (seq a) (str " " a)) ">")]
    (if (and (= 1 (count body)) (nil? (first body)))
      open
      (str open (apply str body) "</" tag ">"))))

(defn- locator-cell [{:keys [binding address]}]
  (esc (or address (pr-str binding))))

(defn matrix-table
  "The visible, parseable matrix for one page's cases. Each row carries the
   five data-sl-* attributes IN THIS ORDER (the unit test parses them)."
  [cases]
  (str "<table class=\"sl-matrix\">"
       "<caption>Support matrix — rows are cases; data-sl-* on each row is the contract</caption>"
       "<thead><tr><th>case</th><th>element</th><th>strategy</th><th>support</th><th>ref</th><th>locator</th><th>note</th></tr></thead>"
       "<tbody>"
       (apply str
              (for [{:keys [case element strategy support ref note] :as c} cases]
                (str "<tr data-sl-case=\"" (esc case) "\""
                     " data-sl-element=\"" (esc element) "\""
                     " data-sl-strategy=\"" (name strategy) "\""
                     " data-sl-support=\"" (name support) "\""
                     " data-sl-ref=\"" (esc (or ref "none")) "\">"
                     "<td>" (esc case) "</td><td>" (esc element) "</td><td>" (name strategy) "</td>"
                     "<td>" (name support) "</td><td>" (esc (or ref "none")) "</td>"
                     "<td><code>" (locator-cell c) "</code></td><td>" (esc note) "</td></tr>")))
       "</tbody></table>"))

(defn page-shell
  "A whole document: title, a nav across the playground, the body, and the
   page's matrix table at the end."
  [{:keys [title lang body cases head]}]
  (str "<!DOCTYPE html>\n<html lang=\"" (or lang "en") "\">\n<head><meta charset=\"utf-8\"><title>" (esc title) "</title>"
       (or head "")
       "</head>\n<body>\n"
       "<nav class=\"sl-nav\">"
       "<a href=\"/playground\">Playground</a> · "
       (str/join " · " (for [[k path] (sort-by key pages)] (str "<a href=\"" path "\">" (name k) "</a>")))
       " · <a href=\"/playground/matrix.edn\">matrix.edn</a></nav>\n"
       "<h1>" (esc title) "</h1>\n"
       body
       "\n<section class=\"sl-matrix-section\"><h2>Support matrix</h2>" (matrix-table cases) "</section>\n"
       "</body>\n</html>"))
