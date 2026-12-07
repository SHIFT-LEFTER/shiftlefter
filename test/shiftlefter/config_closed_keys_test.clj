(ns shiftlefter.config-closed-keys-test
  "sl-ev84 and sl-6q0n (Warden pass 3, A15 and A33; Chair 11-24): config
   keys and values that loaded clean and were silently not applied.

   - Below the top level, a key its block does not read is
     :config/unknown-key, read off ::config by `spec-keys` — the Warden's
     `:max-paralel`, `[:runner :report :junit]`, `:unknown-objekt`, a
     `:parser` typo.
   - A :runner / :parser value its spec refuses is :config/invalid-value —
     `:halt-on-observation-failure :runn` read as false.
   - An interface's :config and :shared-impl? are typed, and so is every
     value an adapter's :config-spec declares (`:headless \"false\"` is
     truthy); a Playwright :channel off :chromium is refused at planning.
   - An adapter name a setup.clj group declares is the project's own: its
     :config is not checked against the bundled adapter's keys (R12)."
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.adapters.registry :as registry]
            [shiftlefter.config :as config]
            [shiftlefter.runner.core :as core]))

(def ^:private tables {:adapter-config-keys (registry/config-keys-by-adapter)
                       :adapter-opts (registry/adapter-opts-by-adapter)})

(defn- errors
  "normalize's errors for `cfg` laid over the defaults, as the run path
   sees it."
  [cfg]
  (:errors (config/normalize (merge-with #(if (map? %1) (merge %1 %2) %2)
                                         config/default-config cfg)
                             tables)))

(defn- of-type [t es] (filterv #(= t (:type %)) es))

(deftest a-nested-key-its-block-does-not-read-is-a-planning-error
  (doseq [[label cfg path msg]
          [["the runner typo" {:runner {:step-paths [] :allow-pending? false :max-paralel 4}}
            [:runner :max-paralel] "[:runner] has unknown key :max-paralel — [:runner] takes"]
           ["a report key" {:runner {:step-paths [] :allow-pending? false :report {:junit "x.xml"}}}
            [:runner :report :junit] "[:runner :report] has unknown key :junit — [:runner :report] takes :html :junit-xml; did you mean :junit-xml?"]
           ["an enforcement kind" {:enforcement {:unknown-objekt :error}}
            [:enforcement :unknown-objekt] "did you mean :unknown-object?"]
           ["a parser typo" {:parser {:dialect "en" :dialekt "fr"}}
            [:parser :dialekt] "[:parser] has unknown key :dialekt — [:parser] takes :dialect; did you mean :dialect?"]
           ["a glossaries key" {:glossaries {:verb ["v.edn"]}}
            [:glossaries :verb] "did you mean :verbs?"]
           ["a costume entry" {:interfaces {:web {:type :web :adapter :etaoin}}
                               :costumes {:alice {:interface :web :interfce :web}}}
            [:costumes :alice :interfce] "[:costumes :alice] has unknown key :interfce"]]]
    (testing label
      (let [es (of-type :config/unknown-key (errors cfg))]
        (is (= 1 (count es)) (pr-str es))
        (is (= path (get-in (first es) [:data :path])))
        (is (str/includes? (str (:message (first es))) msg) (:message (first es))))))
  (testing "every key the defaults carry, and :interfaces / :timing (their own checks), pass"
    (is (= [] (of-type :config/unknown-key (errors {}))))
    (is (= [] (of-type :config/unknown-key (errors {:timing {:deadline-ms 100}
                                                     :interfaces {:web {:type :web :adapter :etaoin
                                                                        :config {:headless true}}}}))))))

(deftest a-value-its-spec-refuses-is-a-planning-error
  (doseq [[label runner path msg]
          [["the halt typo" {:halt-on-observation-failure :runn} [:runner :halt-on-observation-failure]
            "[:runner :halt-on-observation-failure] must be false or true or one of :group :run, got: :runn"]
           ["a string boolean" {:allow-pending? "yes"} [:runner :allow-pending?]
            "[:runner :allow-pending?] must be true or false, got: \"yes\""]
           ["a zero bound" {:max-parallel 0} [:runner :max-parallel]
            "[:runner :max-parallel] must be a positive integer, got: 0"]
           ["a report path" {:report {:junit-xml 5}} [:runner :report :junit-xml]
            "must be a string or nil, got: 5"]]]
    (testing label
      (let [es (of-type :config/invalid-value
                        (errors {:runner (merge {:step-paths [] :allow-pending? false} runner)}))]
        (is (= [path] (mapv (comp :path :data) es)) (pr-str es))
        (is (str/includes? (str (:message (first es))) msg) (:message (first es))))))
  (testing ":parser too"
    (is (= [[:parser :dialect]] (mapv (comp :path :data)
                                      (of-type :config/invalid-value (errors {:parser {:dialect 3}}))))))
  (testing "[:runner :seed] and [:runner :capture] too (sl-ct0v, superseding their warnings)"
    (is (= [[:runner :capture :screenshot] [:runner :seed]]
           (mapv (comp :path :data)
                 (of-type :config/invalid-value
                          (errors {:runner {:step-paths [] :allow-pending? false :seed -8
                                            :capture {:screenshot :sometimes}}})))))))

(deftest interface-values-are-typed
  (let [web (fn [m] {:interfaces {:web (merge {:type :web :adapter :etaoin} m)}})]
    (testing "a non-map :config"
      (let [es (of-type :config/invalid-interface (errors (web {:config "headless"})))]
        (is (= 1 (count es)))
        (is (str/includes? (:message (first es)) ":config must be a map of the adapter's settings, got: \"headless\""))))
    (testing ":shared-impl? is a boolean"
      (is (str/includes? (str (:message (first (of-type :config/invalid-interface (errors (web {:shared-impl? "true"}))))))
                         ":shared-impl? must be true or false")))
    (doseq [[label adapter cfg path msg]
            [[":headless \"false\" is truthy" :etaoin {:headless "false"} [:config :headless]
              "[:interfaces :web :config :headless] must be true or false for the :etaoin adapter, got: \"false\""]
             ["on Playwright too" :playwright {:headless "false"} [:config :headless] "must be true or false"]
             ["a string timeout" :etaoin {:page-load-timeout-ms "soon"} [:config :page-load-timeout-ms]
              "must be a positive integer for the :etaoin adapter, got: \"soon\""]
             ["a non-map :adapter-opts" :playwright {:adapter-opts "chrome"} [:config :adapter-opts]
              "must be a map for the :playwright adapter, got: \"chrome\""]]]
      (testing label
        (let [es (of-type :config/invalid-interface-config (errors (web {:adapter adapter :config cfg})))]
          (is (= [path] (mapv (comp :path :data) es)) (pr-str es))
          (is (str/includes? (str (:message (first es))) msg) (:message (first es))))))
    (testing ":members keeps its own message (one error, not two)"
      (let [es (errors (web {:adapter :playwright :config {:members :fast}}))]
        (is (= [:config/invalid-members] (mapv :type es)) (pr-str es))))
    (testing "Playwright :channel with a non-Chromium type is refused at planning"
      (let [es (of-type :config/invalid-adapter-opts
                        (errors (web {:adapter :playwright
                                      :config {:adapter-opts {:channel "chrome" :browser-type :firefox}}})))]
        (is (= 1 (count es)) (pr-str es))
        (is (str/includes? (:message (first es))
                           ":channel] \"chrome\" needs the :chromium browser type (got :firefox)"))))
    (testing "…and passes on Chromium, the default type"
      (is (empty? (errors (web {:adapter :playwright :config {:adapter-opts {:channel "chrome"}}}))))
      (is (empty? (errors (web {:adapter :playwright
                                :config {:adapter-opts {:channel "msedge" :browser-type :chromium}}})))))))

(deftest a-declared-adapter-is-the-projects-own
  (let [es (errors {:interfaces {:sms {:type :sms :adapter :sms-mock :config {:my-key 1}}}})]
    (testing "the bundled adapter's check, keyed by its name"
      (is (= [:sms-mock] (mapv config/adapter-checked es)) (pr-str es)))
    (testing "dropped when a setup group declares that name"
      (is (= [] (config/drop-declared-adapter-errors es #{:sms-mock})))
      (is (= es (config/drop-declared-adapter-errors es #{:etaoin}))))))

;; -----------------------------------------------------------------------------
;; R12 end to end: the dry run of a project that replaces :sms-mock
;; -----------------------------------------------------------------------------

(defn- spit-file [dir rel content]
  (let [target (fs/path dir rel)]
    (fs/create-dirs (fs/parent target))
    (spit (str target) content)))

(defn- dry-run [dir]
  (let [out (java.io.StringWriter.)
        err (java.io.StringWriter.)
        result (binding [*out* out *err* err]
                 (core/execute! {:paths [] :dry-run true :no-color true
                                 :config-path (str (fs/path dir "shiftlefter.edn"))
                                 :step-paths [(str (fs/path dir "steps"))]}))]
    {:exit (:exit-code result) :err (str err)}))

(defn- project! [dir declared?]
  (spit-file dir "shiftlefter.edn"
             (pr-str {:runner {:step-paths []}
                      :interfaces {:sms {:type :sms :adapter :sms-mock :config {:my-key 1}}}}))
  (spit-file dir "features/p.feature" "Feature: P\n  Scenario: s\n    Given a trivial step\n")
  (spit-file dir "steps/p.clj"
             "(ns closed-keys-steps (:require [shiftlefter.stepengine.registry :refer [defstep]]))
              (defstep #\"a trivial step\" [] nil)")
  (spit-file dir "setup.clj"
             (str "(ns setup)
                   (def setups
                     [{:label \"g\""
                  (when declared? " :adapters [{:name :sms-mock :provides []}]")
                  " :start (fn [_] {})
                    :features [\"features/p.feature\"]}])")))

(deftest a-replaced-adapter-is-not-checked-against-the-bundled-keys
  (testing "declared in setup.clj: the project's adapter reads its own :config"
    (let [dir (str (fs/create-temp-dir {:prefix "sl-closed-keys-"}))]
      (try
        (project! dir true)
        (let [{:keys [exit err]} (dry-run dir)]
          (is (= 0 exit) err)
          (is (not (str/includes? err ":my-key")) err))
        (finally (fs/delete-tree dir)))))
  (testing "not declared: the bundled :sms-mock's keys apply, exit 2"
    (let [dir (str (fs/create-temp-dir {:prefix "sl-closed-keys-"}))]
      (try
        (project! dir false)
        (let [{:keys [exit err]} (dry-run dir)]
          (is (= 2 exit) err)
          (is (str/includes? err "Interface :sms :config has unknown key :my-key") err))
        (finally (fs/delete-tree dir))))))

(deftest every-config-on-disk-still-loads-clean
  ;; the examples' and the repo's own configs: no false refusal
  (let [files (concat (fs/glob "examples" "*/sl/shiftlefter.edn")
                      (fs/glob "examples" "*/shiftlefter.edn"))]
    (is (<= 8 (count files)) (str "the sweep found " (count files) " configs"))
    (doseq [f files
            :let [cfg (edn/read-string (slurp (str f)))]]
      (testing (str f)
        (is (= [] (into (of-type :config/unknown-key (errors cfg))
                        (of-type :config/invalid-value (errors cfg)))))))))
