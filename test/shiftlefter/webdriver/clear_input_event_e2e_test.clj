(ns shiftlefter.webdriver.clear-input-event-e2e-test
  "sl-uxa7 — emptying a field tells the page, on both backends.

   A form whose model is updated only by the `input` event (what an Angular
   reactive form, or a React or Vue controlled input, listens for) and a
   Save that copies the MODEL out. A person who empties the field and saves
   has saved an empty value. `clears` on the WebDriver backend was the bare
   W3C Element Clear: the field emptied, `change` fired, `input` did not,
   the model kept the old value and the save sent it. Two scenarios in the
   Conduit proofs project sat blocked as an app defect because of it.

   What is pinned here, the same on both backends:
   - `clears`, then Save: the saved value is empty, and the page saw an
     `input` event;
   - `fill!` with an empty text likewise (a `{token}` holding nothing);
   - `clears` then `fills`: the new text alone;
   - an already empty field: no error, nothing saved but the empty value;
   - a textarea and a number input, the same as a text input;
   - controls that do not take typing are left to the driver's own clear,
     as before: a date input ends empty; a read-only input is still the
     driver's refusal, never a silent no-op.

   Gates: SHIFTLEFTER_LIVE_PLAYWRIGHT=1 and SHIFTLEFTER_LIVE_WEBDRIVER=1.
   Headless. The page is served by a handler in this file."
  (:require [shiftlefter.webdriver.playwright.browser :as pw-browser]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [etaoin.api :as eta]
            [shiftlefter.adapters.etaoin :as eta-adapter]
            [shiftlefter.adapters.playwright :as pw-adapter]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.capabilities.ctx :as cap]
            [shiftlefter.demo.fixture.server :as srv]
            [shiftlefter.examples.e2e-helpers :as h]
            [shiftlefter.stepdefs.browser]
            [shiftlefter.stepengine.bind :as bind]
            [shiftlefter.stepengine.bindings :as bindings]
            [shiftlefter.stepengine.registry :as registry]))

;; -----------------------------------------------------------------------------
;; The page: a model that hears only `input`
;; -----------------------------------------------------------------------------

(def ^:private fields
  "id → [tag-or-type prefilled value]"
  {"name"  ["text" "old value"]
   "bio"   ["textarea" "old bio"]
   "age"   ["number" "42"]
   "blank" ["text" ""]
   "day"   ["date" "2026-11-18"]
   "fixed" ["readonly" "cannot change"]})

(def ^:private page-html
  (str
   "<!doctype html><html><head><title>Model on input</title></head><body><form>"
   (str/join
    (for [[id [kind value]] fields]
      (case kind
        "textarea" (str "<textarea id='" id "'>" value "</textarea>")
        "readonly" (str "<input id='" id "' type='text' readonly value='" value "'>")
        (str "<input id='" id "' type='" kind "' value='" value "'>"))))
   "<button id='save' type='button'>Save</button></form>"
   "<script>"
   "window.model = {}; window.saved = null; window.events = {};"
   "document.querySelectorAll('input,textarea').forEach(function (e) {"
   "  window.model[e.id] = e.value; window.events[e.id] = [];"
   "  e.addEventListener('input', function () { window.model[e.id] = e.value; window.events[e.id].push('input'); });"
   "  e.addEventListener('change', function () { window.events[e.id].push('change'); });"
   "});"
   "document.getElementById('save').addEventListener('click', function () {"
   "  window.saved = JSON.parse(JSON.stringify(window.model)); });"
   "</script></body></html>"))

;; -----------------------------------------------------------------------------
;; A browser per backend
;; -----------------------------------------------------------------------------

(defn- open-backend [adapter]
  (case adapter
    :playwright (let [c (:ok (pw-adapter/create-browser {:headless true}))
                      b (:browser c)]
                  {:browser b
                   :js! (fn [script] (.evaluate (pw-browser/page-of b) script))
                   :close! #(pw-adapter/close-browser c)})
    :etaoin (let [c (:ok (eta-adapter/create-browser {:headless true}))
                  b (:browser c)]
              {:browser b
               :js! (fn [script] (eta/js-execute (:driver b) (str "return " script ";")))
               :close! #(eta-adapter/close-browser c)})))

(defn- with-backend [adapter f]
  (let [{:keys [server port]} (srv/start-server
                               (fn [_] {:status 200
                                        :headers {"Content-Type" "text/html; charset=utf-8"}
                                        :body page-html}))
        {:keys [browser js! close!]} (open-backend adapter)]
    (try
      (registry/clear-registry!)
      (require 'shiftlefter.stepdefs.browser :reload)
      (f {:browser browser
          :js! js!
          :fresh! #(bp/open-to! browser (str "http://127.0.0.1:" port "/"))})
      (finally
        (close!)
        (srv/stop-server server)))))

(defn- run-step!
  "Run builtin step `text` on `browser`; → nil, or the exception it threw."
  [browser text]
  (let [ctx (cap/assoc-capability {} :web browser :ephemeral :alice)
        stepdef (or (first (filter #(re-matches (:pattern %) text) (registry/all-stepdefs)))
                    (throw (ex-info (str "no stepdef for " text) {})))
        matcher (doto (re-matcher (:pattern stepdef) text) (.matches))
        raw (mapv #(.group matcher %) (range 1 (inc (.groupCount matcher))))
        kinds (bind/default-slot-kinds (:metadata stepdef) (count raw))
        captures (:ok (bindings/normalize-captures raw kinds ctx))
        args (if (= (:arity stepdef) (inc (count captures))) (into [ctx] captures) captures)]
    (binding [shiftlefter.stepdefs.browser/*retry-timeout-ms* 1500
              shiftlefter.stepdefs.browser/*wait-timeout-ms* 1500]
      (try (apply (:fn stepdef) args) nil
           (catch Exception e e)))))

(defn- saved [js! id] (js! (str "window.saved && window.saved['" id "']")))
(defn- events [js! id] (js! (str "window.events['" id "'].join(',')")))
(defn- shown [js! id] (js! (str "document.getElementById('" id "').value")))

;; -----------------------------------------------------------------------------
;; The cases
;; -----------------------------------------------------------------------------

(defn- emptying-a-field-tells-the-page [adapter]
  (with-backend adapter
    (fn [{:keys [browser js! fresh!]}]
      (let [step! (fn [text]
                    (let [e (run-step! browser text)]
                      (is (nil? e) (str text " threw: " (some-> e ex-message)))))]
        (doseq [id ["name" "bio" "age"]]
          (testing (str adapter ": clears #" id ", then Save — the saved value is empty")
            (fresh!)
            (step! (str ":alice clears {:id \"" id "\"}"))
            (step! ":alice clicks {:id \"save\"}")
            (is (= "" (shown js! id)) "the field shows empty")
            (is (= "" (saved js! id)) "and the model the page saved is empty too")
            (is (str/includes? (events js! id) "input") "the page saw an input event")))

        (testing (str adapter ": fill! with an empty text is the same as clears."
                      " No step can write `fills X with ''` (the quoted text"
                      " must hold a character), but a `{token}` whose value is"
                      " empty reaches the adapter this way")
          (fresh!)
          (bp/fill! browser {:q {:id "name"}} "")
          (step! ":alice clicks {:id \"save\"}")
          (is (= "" (shown js! "name")))
          (is (= "" (saved js! "name"))))

        (testing (str adapter ": clears, then fills — the new text alone")
          (fresh!)
          (step! ":alice clears {:id \"name\"}")
          (step! ":alice fills {:id \"name\"} with 'new value'")
          (step! ":alice clicks {:id \"save\"}")
          (is (= "new value" (saved js! "name"))))

        (testing (str adapter ": an already empty field — no error, still empty")
          (fresh!)
          (step! ":alice clears {:id \"blank\"}")
          (step! ":alice clicks {:id \"save\"}")
          (is (= "" (saved js! "blank"))))

        (testing (str adapter ": clearing one field leaves the others as they were")
          (fresh!)
          (step! ":alice clears {:id \"name\"}")
          (is (= "old bio" (shown js! "bio")))
          (is (= "42" (shown js! "age"))))

        (testing (str adapter ": a date input is left to the driver's own clear and ends empty")
          (fresh!)
          (step! ":alice clears {:id \"day\"}")
          (is (= "" (shown js! "day"))))

        (testing (str adapter ": a read-only input is refused, never silently skipped")
          (fresh!)
          (let [e (binding [bp/*op-timeout-ms* 1500]
                    (run-step! browser ":alice clears {:id \"fixed\"}"))]
            (is (instance? Exception e) "clears on a read-only input threw")
            (is (= "cannot change" (shown js! "fixed")))))))))

(deftest ^:e2e emptying-a-field-tells-the-page-etaoin
  (if h/live?
    (emptying-a-field-tells-the-page :etaoin)
    (is true "skipped: SHIFTLEFTER_LIVE_WEBDRIVER unset")))

(deftest ^:e2e emptying-a-field-tells-the-page-playwright
  (if h/live-playwright?
    (emptying-a-field-tells-the-page :playwright)
    (is true "skipped: SHIFTLEFTER_LIVE_PLAYWRIGHT unset")))
