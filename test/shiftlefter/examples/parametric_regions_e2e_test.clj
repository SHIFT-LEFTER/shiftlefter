(ns shiftlefter.examples.parametric-regions-e2e-test
  "Internal validator for examples/08-parametric-regions (sl-5va3, the sl-ltlf
   rider). The example teaches the two parametric forms of a named location —
   a `:name` segment (`/playground/items/:id`) and a trailing splat
   (`/playground/docs/*`) — and why navigation to such a region is by
   affordance. This file is its live proof, in the 05/06 pattern (see
   e2e-helpers for why a validator exists beside the .feature file).

   Three layers:

   - Ungated, in the bare unit run: the example's intents load; the shipped
     feature plans clean (the sl-ybox rot guard for 08); the counterexample
     (`sl/counterexample/`, a feature navigating straight to Item) is a
     planning error carrying the intent's def-site — and a dry run never
     opens a browser (sl-nart), which is the \"nothing opened\" half.
   - Live surface matrix, the SAME body under both backends (gates:
     SHIFTLEFTER_LIVE_WEBDRIVER for Etaoin, SHIFTLEFTER_LIVE_PLAYWRIGHT=1
     for Playwright): click into item 7 from the list and the region
     assertion passes on a URL nobody typed; the literal region it left is a
     mismatch naming its path; `exactly` is untouched beside it; the splat
     region covers its index and its nested child (zero-or-more, live).
   - The shipped feature itself, run live in-process under BOTH backends
     (Tower pin, fisk 11-02): Etaoin from the example dir as committed;
     Playwright from a temp copy of the same sl/ project with only the
     config's :adapter swapped — the config file is the one seam the runner
     reads, and setup.clj must stay sibling-of-config, so the whole project
     dir travels. The example's own config stays :etaoin."
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.browser.url-match :as url-match]
            [shiftlefter.examples.e2e-helpers :as h]
            [shiftlefter.intent.loader :as loader]
            [shiftlefter.intent.resolve :as intent-resolve]
            [shiftlefter.project-context :as pc]
            [shiftlefter.runner.core :as rc]
            ;; Side-effect: registers the :regions page family.
            [shiftlefter.demo.fixture.regions]))

(def ^:private ex-08 "examples/08-parametric-regions/sl/")
(def ^:private intents-dir (str ex-08 "glossary/intents"))

;; -----------------------------------------------------------------------------
;; Ungated: load, plan, and the counterexample
;; -----------------------------------------------------------------------------

(deftest example-intents-load-clean
  (let [{:keys [ok errors]} (loader/load-all-intents intents-dir)
        path-of (fn [intent-name] (get-in (loader/get-location ok intent-name) [:web :path]))]
    (is (nil? errors))
    (is (= #{"Items" "ItemLink" "Item" "Docs"} (set (:intents ok))))
    (testing "the two parametric forms, as declared"
      (is (url-match/parametric-path? (path-of "Item")))
      (is (= [:id] (url-match/path-params (path-of "Item"))))
      (is (url-match/parametric-path? (path-of "Docs")))
      (is (not (url-match/parametric-path? (path-of "Items")))))))

(defn- execute-quietly!
  "rc/execute! with the runner's console captured, so green suite runs don't
   print its report. `project-dir` ends in `sl/`."
  [project-dir sub-path opts]
  (let [result (atom nil)]
    (with-out-str
      (reset! result
              (rc/execute! (merge {:paths [(str project-dir sub-path)]
                                   :project-context (pc/resolve {:config-path (str project-dir "shiftlefter.edn")})}
                                  opts))))
    @result))

(defn- group-results
  "The per-group result maps of a setup.clj run (the example declares two
   groups; a CLI path selects one). A live run nests the group's result
   under :result; a dry run's group entry IS the result map."
  [result]
  (map #(or (:result %) %) (:groups result)))

(deftest shipped-feature-plans-clean
  (let [result (execute-quietly! ex-08 "features" {:dry-run true})]
    (testing "08 binds both scenarios through its setup.clj group"
      (is (= 0 (:exit-code result)))
      (is (= 2 (reduce + 0 (map (comp count :plans) (group-results result))))))))

(deftest counterexample-is-a-planning-error-with-def-site
  (let [result (execute-quietly! ex-08 "counterexample" {:dry-run true})
        issues (mapcat #(get-in % [:diagnostics :svo-issues]) (group-results result))
        issue  (first (filter #(= :svo/unfilled-location-params (:type %)) issues))]
    (testing "exit 2, planning failed, one unfilled-location-params error"
      (is (= 2 (:exit-code result)))
      (is (= :planning-failed (:status result)))
      (is (= 1 (count issues)))
      (is (some? issue)))
    (when issue
      (testing "the issue names the parameter, the pattern and the intent's def-site"
        (is (= :error (:severity issue)))
        (is (= [:id] (:params issue)))
        (is (= "/playground/items/:id" (:location-path issue)))
        (is (= "Item" (:object issue)))
        (is (str/ends-with? (get-in issue [:def-site :file]) "glossary/intents/item.edn"))
        (is (pos-int? (get-in issue [:def-site :line])))
        (is (str/includes? (:message issue) "by affordance"))
        (is (str/includes? (:message issue) "'should be on Item' still asserts the region"))))))

;; -----------------------------------------------------------------------------
;; Live surface matrix — one body, both backends
;; -----------------------------------------------------------------------------

(defn- landed-url [browser] (str (bp/get-url browser)))

(defn- region-mismatch
  "url-match/region-match of the named location's resolved URL against the
   browser's: nil when on-region, else the mismatch map."
  [{:keys [browser intents base-url]} intent-name]
  (url-match/region-match (:ok (intent-resolve/resolve-location intents intent-name :web base-url))
                          (landed-url browser)))

(defn- wait-for-url
  "Poll until the browser's URL satisfies `pred` (a click-triggered
   navigation may still be settling), up to ~3s. Returns the URL."
  [browser pred]
  (let [deadline (+ (System/currentTimeMillis) 3000)]
    (loop []
      (let [u (landed-url browser)]
        (if (or (pred u) (> (System/currentTimeMillis) deadline))
          u
          (do (Thread/sleep 50) (recur)))))))

(defn- surface-assertions
  "Shared by the Etaoin and Playwright validators: same assertions, same live
   DOM, whichever backend resolves. Starts on /playground/items."
  [{:keys [browser intents resolve base-url] :as ctx}]
  (testing "(a) the list is on Items — a literal region, matched as before"
    (is (nil? (region-mismatch ctx "Items"))))

  (testing "(b) clicking the seventh link lands on Item: the pattern matches a URL nobody typed"
    (bp/click! browser (resolve "Items.item[7].link"))
    (is (str/ends-with? (wait-for-url browser #(str/ends-with? % "/playground/items/7"))
                        "/playground/items/7"))
    (is (= (str base-url "/playground/items/:id")
           (:ok (intent-resolve/resolve-location intents "Item" :web base-url)))
        "resolve-location hands the region assertion the declared pattern, verbatim")
    (is (nil? (region-mismatch ctx "Item"))))

  (testing "(c) and it is no longer on Items — the mismatch names the literal it expected"
    (let [m (region-mismatch ctx "Items")]
      (is (some? m))
      (is (= "/playground/items" (:expected m)))
      (is (str/includes? (:message m) "Expected region '/playground/items'"))))

  (testing "(d) the item page's heading carries the id"
    (is (= "Item 7" (h/text-of browser (resolve "Item.heading")))))

  (testing "(e) `exactly` is untouched: one URL, character by character"
    (is (nil? (url-match/exact-match (str base-url "/playground/items/7") (landed-url browser))))
    (is (some? (url-match/exact-match (str base-url "/playground/items/8") (landed-url browser)))))

  (testing "(f) the splat region covers its index and its nested child, and nothing else"
    (bp/open-to! browser (str base-url "/playground/docs"))
    (is (nil? (region-mismatch ctx "Docs")) "zero segments after the splat")
    (is (= "Docs" (h/text-of browser (resolve "Docs.heading"))))
    (bp/click! browser (resolve "Docs.guide-link"))
    (wait-for-url browser #(str/ends-with? % "/playground/docs/guide/intro"))
    (is (nil? (region-mismatch ctx "Docs")) "two segments after the splat")
    (is (= "Intro" (h/text-of browser (resolve "Docs.heading"))))
    (bp/open-to! browser (str base-url "/playground/items"))
    (let [m (region-mismatch ctx "Docs")]
      (is (some? m))
      (is (= "/playground/docs/*" (:expected m))))))

(def ^:private surface-opts
  {:intents-dir intents-dir :pages [:regions] :path "/playground/items"})

(deftest ^:e2e parametric-regions-surface
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (h/run-against* surface-opts surface-assertions)))

(deftest ^:e2e parametric-regions-surface-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (h/run-against* (assoc surface-opts :adapter :playwright) surface-assertions)))

;; -----------------------------------------------------------------------------
;; The shipped feature, live, under both backends
;; -----------------------------------------------------------------------------

(defn- project-copy-with-adapter!
  "Copy the example's sl/ project to a fresh temp dir with ONLY the config's
   :adapter swapped. Returns the copy's path (ending in `sl/`); the caller
   deletes the temp dir."
  [adapter]
  (let [tmp  (fs/create-temp-dir {:prefix "sl-5va3-"})
        copy (fs/path tmp "sl")]
    (fs/copy-tree ex-08 copy)
    (let [cfg-file (fs/file (fs/path copy "shiftlefter.edn"))
          cfg      (edn/read-string (slurp cfg-file))]
      (spit cfg-file (pr-str (assoc-in cfg [:interfaces :web :adapter] adapter))))
    (str copy "/")))

(defn- run-shipped-feature!
  "Run sl/features/ live in-process. Returns {:exit-code :scenarios}; cleans
   up the run dir (and the temp project, for a copy)."
  [adapter]
  (let [project-dir (if (= :etaoin adapter) ex-08 (project-copy-with-adapter! adapter))
        result (execute-quietly! project-dir "features" {})]
    (try
      {:exit-code (:exit-code result)
       :scenarios (mapcat (fn [g] (get-in g [:result :scenarios])) (:groups result))}
      (finally
        (when-let [run-dir (or (:results-dir result)
                               (some :results-dir (group-results result)))]
          (fs/delete-tree run-dir))
        (when-not (= :etaoin adapter)
          (fs/delete-tree (fs/parent (str/replace project-dir #"/$" ""))))))))

(defn- shipped-feature-assertions [adapter]
  (let [{:keys [exit-code scenarios]} (run-shipped-feature! adapter)]
    (testing (str "the shipped example runs green under " (name adapter))
      (is (= 0 exit-code))
      (is (= 2 (count scenarios)))
      (is (every? #(= :passed (:status %)) scenarios)
          (pr-str (map (juxt :name :status) scenarios))))))

(deftest ^:e2e shipped-feature-runs-green
  (if-not h/live?
    (is true "skipped — SHIFTLEFTER_LIVE_WEBDRIVER not set")
    (shipped-feature-assertions :etaoin)))

(deftest ^:e2e shipped-feature-runs-green-playwright
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (shipped-feature-assertions :playwright)))
