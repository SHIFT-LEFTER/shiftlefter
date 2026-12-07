(ns shiftlefter.homepage-edn-select-test
  "sl-2mwq: scripts/homepage/edn-select.clj derives the homepage's failure
   fragment from a captured report.html — the --edn envelope REBUILT from the
   report's island (the same scenario envelopes the --edn reporter
   accumulates, through the --edn reporter's own `build-summary`) — so the
   hero card's numbers (the fragment's :attempts, the rendered row's polls)
   come from ONE measurement instead of two `sl run`s whose poll counts could
   differ by one (26 vs 27 at v0.5.7). The script is `load-file`d here: its
   main block runs only when *command-line-args* are present."
  (:require [babashka.fs :as fs]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.runner.report.edn :as report-edn]
            [shiftlefter.runner.report.html :as html]
            [shiftlefter.runner.reporter :as reporter]))

(def ^:private script-ns (create-ns 'shiftlefter.homepage.edn-select-script))

(defn- load-script! []
  (binding [*ns* script-ns *command-line-args* nil]
    ;; a create-ns namespace refers nothing — give it clojure.core, as
    ;; clojure.main's `user` has it when the script runs from the CLI
    (refer-clojure)
    (load-file "scripts/homepage/edn-select.clj")))

(defn- script-fn [sym]
  (or (ns-resolve script-ns sym)
      (throw (ex-info (str "edn-select.clj defines no " sym) {:sym sym}))))

(def ^:private run-ctx
  {:run-id "r-1" :project-name "hero" :version "0.5.8"
   :started-at "2026-10-20T20:00:00" :project-root "/proj" :allow-pending? false})

(def ^:private pickle
  {:pickle/id #uuid "0f993b89-948d-42ba-aa14-0b8da6b9feb8"
   :pickle/name "removes the <b>last</b> item"
   :pickle/feature-name "Cart"
   :pickle/source-file "/proj/sl/features/cart.feature"
   :pickle/location {:line 3}})

(def ^:private failed-step
  ;; the hero shape: a verify step that polled 27 times, then timed out
  {:step {:step/id #uuid "1b2c3d4e-0000-4000-8000-000000000001"
          :step/keyword "Then"
          :step/text "Cart.items[-1].status should see text 'removed'"
          :step/location {:line 7}}
   :status :failed :duration-ms 3006.0
   :poll-counts {:attempts 27 :answered 0 :threw 27 :observation-throws 0}
   :error {:type :step/exception :message "Timed out after 3006ms"
           :exception-class "clojure.lang.ExceptionInfo"
           :error/class :assertion}
   :attachments [{:kind :screenshot :path "attachments/x/failure-screenshot-web-shopper.png"
                  :media-type "image/png"}]})

(def ^:private scenarios
  ;; the envelopes every reporter receives, in plan order
  [(reporter/scenario-envelope
    {:status :failed :duration-ms 3100.0
     :plan {:plan/pickle pickle}
     :steps [{:step {:step/id #uuid "1b2c3d4e-0000-4000-8000-000000000000"
                     :step/keyword "Given" :step/text "a cart with two items"
                     :step/location {:line 5}}
              :status :passed :duration-ms 40.0}
             failed-step]})])

(def ^:private counts {:passed 0 :failed 1 :pending 0 :skipped 0})

(def ^:private island-summary
  ;; the compact run summary the HTML reporter embeds (see the live report:
  ;; run id, seed, exit code, counts, status, results path)
  {:run-id "0f993b89-948d-42ba-aa14-0b8da6b9feb8" :seed 6834461492393815918
   :exit-code 1 :counts counts :status :failed
   :results-path "results/20261020T205550Z/cart"})

(defn- edn-envelope
  "What `sl run --edn` prints for this run: build-summary over the same
   envelopes and counts."
  []
  (report-edn/build-summary (:run-id island-summary) 1
                            {:scenarios scenarios :counts counts}
                            {:seed (:seed island-summary)
                             :results-path (:results-path island-summary)}))

(deftest failure-fragment-from-the-report-equals-the-edn-envelope
  (load-script!)
  (let [read-envelope (script-fn 'read-envelope)
        select (script-fn 'select)
        dir (str (fs/create-temp-dir {:prefix "sl-edn-select-"}))
        html-path (str (fs/path dir "report.html"))
        edn-path (str (fs/path dir "failure.edn"))]
    (try
      (spit html-path (html/build-document {:run-ctx run-ctx :scenarios scenarios
                                            :diagnostics nil :summary island-summary}))
      ;; a capture_cmd'd --edn file: the seed line first, `# exit N` appended
      (spit edn-path (str "run seed: 6834461492393815918\n" (pr-str (edn-envelope)) "\n# exit 1\n"))
      (testing "the report reads back as the --edn envelope of the same run"
        (is (= (edn-envelope) (read-envelope html-path))))
      (testing "the --edn capture still reads as before"
        (is (= (edn-envelope) (read-envelope edn-path))))
      (testing "the failure fragment is identical from either source"
        (is (= (select "failure" (read-envelope edn-path))
               (select "failure" (read-envelope html-path))))
        (is (= #{:run/status :run/exit-code :failures :attachments}
               (set (keys (select "failure" (read-envelope html-path)))))))
      (testing "the fragment carries the poll count the rendered row shows, and the evidence"
        (let [fragment (select "failure" (read-envelope html-path))]
          (is (= 27 (get-in fragment [:failures 0 :poll-counts :attempts])))
          (is (= "removes the <b>last</b> item" (get-in fragment [:failures 0 :scenario/name]))
              "the island's \\u003c escape reads back as the character")
          (is (= 1 (count (:attachments fragment))))))
      (finally
        (fs/delete-tree dir)))))
