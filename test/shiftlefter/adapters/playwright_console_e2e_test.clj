(ns shiftlefter.adapters.playwright-console-e2e-test
  "Live: the browser console as captured evidence on the Playwright backend
   (sl-lam0), with the WebDriver backend beside it where the two are
   compared.

   - RULING 2, both halves: a line the page logs AFTER the last Playwright
     call is not in the buffer however long one waits (the library hands
     events to listeners only inside a call), and IS there once the capture
     makes its one cheap call first.
   - an uncaught page exception is captured and marked; a tab the page
     opens is heard (the listener is on the context); a flood past the cap
     starts with the drop line and keeps the newest.
   - a whole run: a failing scenario attaches the console under
     `:on-failure`; under `:every-step` each line lands in exactly one
     step's file. Same feature, both backends.
   - what a multi-argument call, an object and an Error look like in the
     file on each backend (they differ, by design of each tool).

   The page is served by a handler in this file. Gates:
   SHIFTLEFTER_LIVE_PLAYWRIGHT=1, and SHIFTLEFTER_LIVE_WEBDRIVER for the
   WebDriver halves. Headless."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.adapters.etaoin :as eta-adapter]
            [shiftlefter.adapters.playwright :as pw-adapter]
            [shiftlefter.adapters.registry :as registry]
            [shiftlefter.browser.locators :as locators]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.demo.fixture.server :as srv]
            [shiftlefter.examples.e2e-helpers :as h]
            [shiftlefter.runner.core :as rc]
            [shiftlefter.webdriver.playwright.browser :as pw]))

(def ^:private page-html
  (str
   "<!doctype html><html><head><title>Console</title></head><body><h1>Console</h1>"
   "<button id='b' onclick=\"console.log('clicked the button')\">log</button>"
   "<button id='late' onclick=\"setTimeout(() => console.warn('late line'), 200)\">late</button>"
   "<button id='boom' onclick=\"setTimeout(() => { throw new Error('uncaught boom') }, 0)\">boom</button>"
   "<button id='pop' onclick=\"const w = window.open('about:blank'); w.console.log('from the popup')\">pop</button>"
   "<button id='flood' onclick=\"for (let i = 1; i <= 1100; i++) console.log('flood ' + i + '.')\">flood</button>"
   "<button id='shapes' onclick=\"console.log('two', 'args', 3); console.log({a: 1, b: [1, 2]});"
   " console.log(new Error('an error object'))\">shapes</button>"
   "<script>console.log('page loaded')</script>"
   "</body></html>"))

(defn- handler [_]
  {:status 200 :headers {"Content-Type" "text/html; charset=utf-8"} :body page-html})

(defn- with-page
  "Serve the page, open a headless `adapter` browser on it, call
   `(f browser capture!)` where `(capture!)` is the registry's :console
   capture for that adapter → the captured text, or nil."
  [adapter f]
  (let [{:keys [server port]} (srv/start-server handler)
        [create-fn close-fn] (case adapter
                               :etaoin [eta-adapter/create-browser eta-adapter/close-browser]
                               :playwright [pw-adapter/create-browser pw-adapter/close-browser])
        cap (:ok (create-fn {:headless true}))
        spec (registry/capture-spec adapter :console registry/default-registry)]
    (try
      (bp/open-to! (:browser cap) (str "http://127.0.0.1:" port "/"))
      (f (:browser cap) #(:data ((:fn spec) {:handle cap})))
      (finally
        (close-fn cap)
        (srv/stop-server server)))))

(defn- click! [browser id] (bp/click! browser (locators/resolve-locator {:id id})))

;; -----------------------------------------------------------------------------
;; The adapter
;; -----------------------------------------------------------------------------

(deftest ^:e2e the-cheap-call-is-needed-and-works
  (if-not h/live-playwright?
    (is true "skipped: SHIFTLEFTER_LIVE_PLAYWRIGHT unset")
    (with-page :playwright
      (fn [browser capture!]
        (capture!)                      ; start from an empty buffer
        (click! browser "late")         ; logs 200 ms AFTER this, the last Playwright call
        (Thread/sleep 800)
        (testing "NEEDED: without a call, the line has not reached the listener, however long we waited"
          (is (= [] (:entries (pw/drain-console! browser {:pump? false})))))
        (testing "WORKS: the capture makes one cheap call first and finds it"
          (let [text (str (capture!))]
            (is (str/starts-with? text "WARNING console-api ") text)
            (is (str/ends-with? text " late line") text)))))))

(deftest ^:e2e page-errors-popups-and-overflow
  (if-not h/live-playwright?
    (is true "skipped: SHIFTLEFTER_LIVE_PLAYWRIGHT unset")
    (with-page :playwright
      (fn [browser capture!]
        (testing "what the page logged while loading is there from session birth"
          (is (str/ends-with? (str (capture!)) " page loaded")))
        (testing "an empty buffer captures nothing: nil, no file"
          (is (nil? (capture!))))
        (testing "an uncaught exception in the page is captured and marked"
          (click! browser "boom")
          (Thread/sleep 200)
          (let [text (str (capture!))]
            (is (str/starts-with? text "SEVERE page-error ") text)
            (is (str/includes? text "uncaught boom"))))
        (testing "a tab the page opens is heard: the listener is on the context"
          (click! browser "pop")
          (is (str/ends-with? (str (capture!)) " from the popup")))
        (testing "past the cap: the drop line first, the newest kept"
          (click! browser "flood")      ; 1100 lines into a 1000-line buffer
          (let [lines (str/split-lines (str (capture!)))]
            (is (= "DROPPED 100 earlier message(s): the buffer keeps the newest 1000" (first lines)))
            (is (= 1001 (count lines)))
            (is (str/ends-with? (second lines) " flood 101."))
            (is (str/ends-with? (last lines) " flood 1100."))))))))

;; -----------------------------------------------------------------------------
;; What a value looks like in the file, per backend
;; -----------------------------------------------------------------------------

(defn- shapes [adapter]
  (with-page adapter
    (fn [browser capture!]
      (capture!)
      (click! browser "shapes")
      (str (capture!)))))

(deftest ^:e2e values-are-written-the-way-each-tool-writes-them
  ;; errata sl-lam0 — the marker the errata guard test scans for: a pinned
  ;; by-design difference, with its entry in docs/INSTALL-TIERS.md § Errata.
  ;; The two backends do not write a logged value the same way, and neither
  ;; is ours to change: WebDriver hands back the browser's own log line,
  ;; Playwright its own rendering of the arguments.
  (when h/live-playwright?
    (let [text (shapes :playwright)]
      (testing "Playwright: arguments joined by spaces, strings bare, an object previewed"
        (is (str/includes? text " two args 3\n") text)
        (is (str/includes? text " {a: 1, b: Array(2)}\n") text))
      (testing "an Error is its message and stack, over several lines"
        (is (str/includes? text "Error: an error object\n    at ") text))))
  (when h/live?
    (let [text (shapes :etaoin)]
      (testing "WebDriver: strings quoted, an object only named"
        (is (str/includes? text " \"two\" \"args\" 3\n") text)
        (is (re-find #" Object\n" text) text))
      (testing "an Error is its message and stack, over several lines"
        (is (str/includes? text "Error: an error object\n    at ") text))))
  (when-not (or h/live? h/live-playwright?)
    (is true "skipped: no live gate set")))

;; -----------------------------------------------------------------------------
;; A whole run
;; -----------------------------------------------------------------------------

(defn- run-project
  "A temp project whose one scenario clicks the logging button and then
   fails; run under capture `policy` on `adapter`. → {:exit :steps
   :scenario} — each step is {:status :console [file text…]}; :scenario is
   the console files attached to the scenario itself (where an
   `:on-failure` capture lands)."
  [adapter policy]
  (let [{:keys [server port]} (srv/start-server handler)
        root (str (fs/create-temp-dir {:prefix "sl-console-e2e"}))
        feature (str root "/console.feature")]
    (try
      (spit (str root "/shiftlefter.edn")
            (pr-str {:runner {:step-paths []}
                     :interfaces {:web {:type :web :adapter adapter :config {:headless true}}}}))
      (spit feature
            (str "Feature: Console\n"
                 "  Scenario: a click logs, then a check fails\n"
                 "    When :user opens the browser to 'http://127.0.0.1:" port "/'\n"
                 "    And :user clicks {:css \"#b\"}\n"
                 "    Then :user should see {:css \"#no-such-thing\"}\n"))
      (let [result (binding [*out* (java.io.StringWriter.) *err* (java.io.StringWriter.)]
                     (rc/execute! {:paths [feature]
                                   :step-paths []
                                   :config-path (str root "/shiftlefter.edn")
                                   :capture {:console policy}
                                   :no-color true}))
            ;; no setup.clj here, so the run is one implicit group: its
            ;; :result and :group-root sit on the result itself
            group (or (first (:groups result)) result)
            scenario (first (get-in group [:result :scenarios]))
            console-files (fn [x]
                            (vec (for [r (:attachments x)
                                       :when (= :console (:attachment/kind r))]
                                   (slurp (str (fs/path (:group-root group) (:attachment/path r)))))))]
        {:exit (:exit-code result)
         :scenario (console-files scenario)
         :steps (vec (for [s (:steps scenario)]
                       {:status (:status s) :console (console-files s)}))})
      (finally
        (srv/stop-server server)
        (fs/delete-tree root)))))

(defn- whole-run [adapter]
  (testing (str adapter ": under :on-failure the failed scenario carries the console, with the click's line")
    (let [{:keys [exit steps scenario]} (run-project adapter :on-failure)
          captured (concat scenario (mapcat :console steps))]
      (is (= 1 exit))
      (is (= 1 (count captured)) "one console file, for the failure")
      (is (str/includes? (str (first captured)) "clicked the button"))
      (is (str/includes? (str (first captured)) "page loaded")
          "and what was logged earlier in the scenario: nothing drained it before the failure")))
  (testing (str adapter ": under :every-step each line lands in exactly one step's file")
    (let [{:keys [exit steps]} (run-project adapter :every-step)
          files (mapv #(str/join "\n" (:console %)) steps)]
      (is (= 1 exit))
      (is (= [true false false] (mapv #(str/includes? % "page loaded") files))
          "the load's line is in the opening step's file only")
      (is (= [false true false] (mapv #(str/includes? % "clicked the button") files))
          "the click's line is in the click step's file only"))))

(deftest ^:e2e a-whole-run-playwright
  (if h/live-playwright?
    (whole-run :playwright)
    (is true "skipped: SHIFTLEFTER_LIVE_PLAYWRIGHT unset")))

(deftest ^:e2e a-whole-run-etaoin
  (if h/live?
    (whole-run :etaoin)
    (is true "skipped: SHIFTLEFTER_LIVE_WEBDRIVER unset")))
