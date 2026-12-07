(ns shiftlefter.config-interface-keys-test
  "sl-djlc: an unknown key on an interface entry, or in its :config, is a
   planning error — never a setting silently not applied.

   What found the bead: `:pruning :found` on a Playwright interface was read
   by nobody and the interface ran on the default; `:members :current` on a
   WebDriver interface likewise; and our own doc showed `:members` on the
   interface ENTRY, where the adapter (handed the entry's :config map only)
   never saw it.

   Pure half here (`config/normalize` with the registry's key table), the
   hand-off from a config map to the adapter, the bundled adapters' declared
   sets held against their source, and every shipped config. The run path
   (exit 2, orient) is runner/config_truth_test.clj."
  (:require [babashka.fs :as fs]
            [clojure.edn :as edn]
            [clojure.java.io :as io]
            [clojure.spec.alpha :as s]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.adapters.registry :as registry]
            [shiftlefter.config :as config]
            [shiftlefter.stepengine.exec.provisioning :as provisioning]
            [shiftlefter.webdriver.playwright.browser :as pw-browser]))

(def ^:private table {:adapter-config-keys (registry/config-keys-by-adapter)
                      :adapter-opts (registry/adapter-opts-by-adapter)})

(defn- errors
  ([iface] (errors iface table))
  ([iface opts]
   (->> (:errors (config/normalize {:interfaces {:web iface}} opts))
        (filter #(= :config/unknown-interface-key (:type %))))))

(defn- one [iface]
  (let [es (errors iface)]
    (is (= 1 (count es)) (pr-str es))
    (first es)))

;; -----------------------------------------------------------------------------
;; The three cases of the bead, under :config (where an adapter key lives)
;; -----------------------------------------------------------------------------

(deftest a-key-nobody-reads-in-config-is-refused
  (testing "the stale name: :pruning on a Playwright interface"
    (let [{:keys [message data]} (one {:type :web :adapter :playwright
                                       :config {:pruning :found}})]
      (is (= {:interface :web :adapter :playwright :key :pruning :where :config
              ;; sl-6q0n: keyed by the adapter's NAME — a setup.clj group
              ;; that declares :playwright supplies its own
              :adapter-checked :playwright} data))
      (is (str/includes? message "Interface :web :config has unknown key :pruning"))
      (is (str/includes? message "the :playwright adapter reads :adapter-opts :cdp-endpoint :headless :members"))
      (is (str/includes? message "the framework reads :base-url"))
      (is (not (str/includes? message "did you mean"))
          "nothing is close to :pruning: no guess is offered")))
  (testing "the misspelling: :member, with the did-you-mean"
    (let [{:keys [message data]} (one {:type :web :adapter :playwright
                                       :config {:member :found}})]
      (is (= :member (:key data)))
      (is (str/includes? message "did you mean :members?"))))
  (testing "a key another bundled adapter reads: :members on a WebDriver interface"
    (let [{:keys [message data]} (one {:type :web :adapter :etaoin
                                       :config {:members :current}})]
      (is (= {:interface :web :adapter :etaoin :key :members :where :config
              :adapter-checked :etaoin} data))
      (is (str/includes? message ":members is read by the :playwright adapter, not by :etaoin"))
      (is (str/includes? message "the :etaoin adapter reads :adapter-opts :headless :page-load-timeout-ms")))))

;; -----------------------------------------------------------------------------
;; The same three written on the ENTRY (the shape our doc showed)
;; -----------------------------------------------------------------------------

(deftest an-adapter-key-on-the-entry-is-refused-and-told-where-it-goes
  (testing ":members on a Playwright ENTRY: it belongs under :config"
    (let [{:keys [message data]} (one {:type :web :adapter :playwright :members :found})]
      (is (= {:interface :web :adapter :playwright :key :members :where :entry} data))
      (is (str/includes? message "Interface :web has unknown key :members"))
      (is (str/includes? message "an interface entry takes :adapter :config :shared-impl? :timing :type"))
      (is (str/includes? message ":members belongs under :config — write :config {:members …}"))))
  (testing "a framework key on the entry is told the same"
    (is (str/includes? (:message (one {:type :web :adapter :etaoin :base-url "http://x"}))
                       ":base-url belongs under :config")))
  (testing ":members on a WebDriver ENTRY: another adapter's key"
    (is (str/includes? (:message (one {:type :web :adapter :etaoin :members :current}))
                       ":members is a :config key of the :playwright adapter, and this interface's adapter (:etaoin) does not read it")))
  (testing "a key nobody reads, and a misspelt entry key"
    (is (not (str/includes? (:message (one {:type :web :adapter :playwright :pruning :found}))
                            "did you mean")))
    (is (str/includes? (:message (one {:type :web :adapter :etaoin :confg {}}))
                       "did you mean :config?")))
  (testing "the entry set is closed with NO key table too (it needs no adapter)"
    (is (= [:pruning] (mapv (comp :key :data)
                            (errors {:type :web :adapter :playwright :pruning :found} nil))))))

;; -----------------------------------------------------------------------------
;; What is NOT refused
;; -----------------------------------------------------------------------------

(deftest known-keys-and-open-places-pass
  (testing "every declared key of every bundled adapter, plus the framework's and the entry's"
    (doseq [[adapter ks] (:adapter-config-keys table)]
      (is (empty? (errors {:type :web :adapter adapter :shared-impl? false
                           :timing {:deadline-ms 1000}
                           :config (into {:base-url "http://x"} (map (fn [k] [k nil])) (keys ks))}))
          (str adapter))))
  (testing ":adapter-opts is not this check's: its keys are checked against what the adapter reads (sl-0jjj, below)"
    (is (empty? (errors {:type :web :adapter :etaoin
                         :config {:adapter-opts {:anything 1}}}))))
  (testing "an adapter that declares no :config-spec is not checked (a project's own)"
    (is (empty? (errors {:type :web :adapter :my-own :config {:whatever 1 :pruning :x}}))))
  (testing "…but its ENTRY is still the closed set"
    (is (= [:whatever] (mapv (comp :key :data)
                             (errors {:type :web :adapter :my-own :whatever 1})))))
  (testing "a clean config comes back unchanged, with or without the table"
    (let [cfg {:interfaces {:web {:type :web :adapter :playwright
                                  :config {:headless true :members :found
                                           :base-url "http://x"}}}}]
      (is (= cfg (config/normalize cfg table)))
      (is (= cfg (config/normalize cfg)))))
  (testing "one error per key, in key order; other validators still speak"
    (is (= [:a :b] (mapv (comp :key :data)
                         (errors {:type :web :adapter :etaoin :config {:b 1 :a 2}}))))
    (is (= [:config/invalid-interface :config/unknown-interface-key]
           (mapv :type (:errors (config/normalize
                                 {:interfaces {:web {:adapter :etaoin :config {:x 1}}}}
                                 table)))))))

;; -----------------------------------------------------------------------------
;; sl-0jjj: the contents of :adapter-opts, against what each adapter reads
;; -----------------------------------------------------------------------------

(defn- opts-errors [adapter opts]
  (->> (:errors (config/normalize {:interfaces {:web {:type :web :adapter adapter
                                                      :config {:adapter-opts opts}}}}
                                  table))
       (filter #(contains? #{:config/unknown-adapter-opt :config/invalid-adapter-opts :config/invalid-members}
                           (:type %)))
       (mapv (juxt :type (comp :key :data) :message))))

(deftest an-adapter-opts-key-no-adapter-reads-is-refused
  (testing "every key each bundled browser adapter reads passes, with a value that fits"
    (is (= [] (opts-errors :playwright {:browser-type :chromium :channel "chrome" :headless true})))
    (is (= [] (opts-errors :etaoin {:size [1280 720] :prefs {"a" true} :args ["--no-sandbox"]
                                    :path-driver "/x/chromedriver" :headless true :user-agent "ua"
                                    :load-strategy :eager :capabilities {} :port 9515}))))
  (testing "a key the adapter does not read: refused, naming what it reads"
    (let [[[t k m]] (opts-errors :playwright {:slow-mo 5})]
      (is (= [:config/unknown-adapter-opt :slow-mo] [t k]))
      (is (str/includes? m "is not read by the :playwright adapter, which reads :browser-type :channel :headless from :adapter-opts"))))
  (testing "a near miss: did you mean"
    (is (str/ends-with? (last (first (opts-errors :playwright {:chanel "chrome"}))) "; did you mean :channel?")))
  (testing "a key the OTHER adapter reads: says so"
    (is (str/ends-with? (last (first (opts-errors :playwright {:size [1 2]})))
                        "; :size is read by the :etaoin adapter, not by :playwright"))
    (is (str/ends-with? (last (first (opts-errors :etaoin {:channel "chrome"})))
                        "; :channel is read by the :playwright adapter, not by :etaoin")))
  (testing "a value that fails its key's spec: :config/invalid-adapter-opts"
    (is (= [[:config/invalid-adapter-opts :browser-type]] (mapv #(subvec % 0 2) (opts-errors :playwright {:browser-type :chrome}))))
    (is (= [[:config/invalid-adapter-opts :args]] (mapv #(subvec % 0 2) (opts-errors :etaoin {:args "--no-sandbox"})))))
  (testing "one error per key: :size's and :members' own checks keep their messages"
    (is (= [:config/invalid-adapter-opts] (mapv first (opts-errors :etaoin {:size {:width 1 :height 2}}))))
    (is (str/includes? (last (first (opts-errors :etaoin {:size {:width 1 :height 2}}))) "did you mean [1 2]?"))
    (is (= [:config/invalid-members] (mapv first (opts-errors :playwright {:members :found})))))
  (testing "several, in key order"
    (is (= [:a :b] (mapv second (opts-errors :etaoin {:b 1 :a 2})))))
  (testing "an adapter that declares no :adapter-opts-spec is not checked"
    (is (= [] (opts-errors :my-own {:whatever 1})))
    (is (= [] (opts-errors :sms-mock {:whatever 1})))))

(deftest the-key-set-is-read-off-the-one-spec
  (testing "the table is derived from each entry's s/keys form"
    (is (= #{:browser-type :channel :headless}
           (set (keys (get-in (registry/adapter-opts-by-adapter) [:playwright :keys])))))
    (is (= 26 (count (get-in (registry/adapter-opts-by-adapter) [:etaoin :keys])))))
  (testing "a registry entry's :adapter-opts-spec is an optional qualified keyword"
    (let [entry {:factory identity :cleanup identity :provides []}]
      (is (nil? (registry/registry-problems {:mine (assoc entry :adapter-opts-spec ::registry/playwright-adapter-opts)})))
      (is (some? (registry/registry-problems {:mine (assoc entry :adapter-opts-spec :not-qualified)})))
      (is (= {:mine {:spec ::registry/playwright-adapter-opts
                     :keys {:browser-type :shiftlefter.adapters.playwright.opts/browser-type
                            :channel :shiftlefter.adapters.playwright.opts/channel
                            :headless :shiftlefter.adapters.playwright.opts/headless}}}
             (registry/adapter-opts-by-adapter {:mine (assoc entry :adapter-opts-spec ::registry/playwright-adapter-opts)
                                                :other entry}))))))

(deftest playwright-s-declared-opts-are-what-its-launch-reads
  ;; a text check, like the :config-keys one below: the keys the launch
  ;; and its options destructure, minus :members (refused under
  ;; :adapter-opts, read from :config)
  (let [src (slurp (io/resource "shiftlefter/webdriver/playwright/browser.clj"))
        destructured (fn [fn-name]
                       (let [i (str/index-of src (str "(defn " fn-name "\n"))
                             [_ ks] (re-find #"\{:keys \[([^\]]*)\]" (subs src i))]
                         (map keyword (str/split (str/trim ks) #"\s+"))))]
    (is (= #{:browser-type :channel :headless}
           (disj (set (concat (destructured "launch-options") (destructured "launch-playwright-browser"))) :members)
           (set (keys (get-in (registry/adapter-opts-by-adapter) [:playwright :keys])))))))

(deftest etaoin-opts-pin-test
  ;; Tower's condition (11-21): the etaoin key list was read from one
  ;; version's source; a pin change without a re-read fails here
  (let [pinned (get-in (edn/read-string (slurp "deps.edn")) [:deps 'etaoin/etaoin :mvn/version])]
    (is (some? pinned) "deps.edn pins etaoin")
    (is (= pinned registry/etaoin-opts-read-at)
        (str "deps.edn pins etaoin " pinned " but ::etaoin-adapter-opts was read from " registry/etaoin-opts-read-at
             "'s source — re-read -create-driver, -run-driver*, -run-driver and -connect-driver, then update both"))))

;; -----------------------------------------------------------------------------
;; The registry slot
;; -----------------------------------------------------------------------------

(s/def ::mine-a string?)
(s/def ::mine-config (s/keys :opt-un [::mine-a]))

(deftest config-spec-is-an-optional-spec-name-on-a-registry-entry
  ;; sl-6q0n: the key set AND each value's shape, one declaration (was
  ;; sl-djlc's :config-keys set)
  (let [entry {:factory identity :cleanup identity :provides []}]
    (is (nil? (registry/registry-problems {:mine entry})) "absent: fine")
    (is (nil? (registry/registry-problems {:mine (assoc entry :config-spec ::mine-config)})))
    (is (some? (registry/registry-problems {:mine (assoc entry :config-spec #{:a})}))
        "a key set is not a spec name")
    (is (some? (registry/registry-problems {:mine (assoc entry :config-keys #{:a})}))
        "the retired :config-keys is an unknown entry key")
    (is (s/valid? ::registry/registry registry/default-registry))
    (is (= {:mine {:mine-a ::mine-a}}
           (registry/config-keys-by-adapter {:mine (assoc entry :config-spec ::mine-config)
                                             :other entry}))
        "an entry that declares none is absent from the table")))

(def ^:private adapter-sources
  {:etaoin "shiftlefter/adapters/etaoin.clj"
   :playwright "shiftlefter/adapters/playwright.clj"
   :sms-mock "shiftlefter/adapters/sms_mock.clj"
   :sms-twilio "shiftlefter/adapters/twilio.clj"})

(deftest each-bundled-adapter-declares-exactly-the-keys-its-source-reads
  ;; A scan of the adapter's own file for `(get config :k …)` and
  ;; `(:k config)`. It is a text check, not a proof, but it is the check
  ;; that goes red when a key is renamed in the factory and not in the
  ;; registry (the :pruning → :members rename is the case in point).
  (is (= (set (keys adapter-sources)) (set (keys registry/default-registry)))
      "a new bundled adapter joins this guard")
  (doseq [[adapter path] adapter-sources]
    (let [src (slurp (io/resource path))
          read-keys (into #{}
                          (map (fn [[_ a b]] (keyword (or a b))))
                          (re-seq #"\(get config :([a-z-]+)|\(:([a-z-]+)\s+config\)" src))]
      (is (seq read-keys) (str adapter ": the scan found nothing; the pattern has rotted"))
      (is (= read-keys (set (keys (get (registry/config-keys-by-adapter) adapter))))
          (str adapter)))))

;; -----------------------------------------------------------------------------
;; The hand-off: a config map's :config reaches the adapter (never tested
;; before; its absence let the entry-level doc example live)
;; -----------------------------------------------------------------------------

(deftest the-config-map-s-members-reaches-the-playwright-launch
  (let [asked (atom [])
        provision #'provisioning/provision-capability
        run (fn [iface]
              (reset! asked [])
              (with-redefs [pw-browser/launch-playwright-browser
                            (fn [opts] (swap! asked conj opts) ::browser)]
                (provision :web {:web iface} nil))
              (first @asked))]
    (testing ":config {:members :found} asks the launch for :found"
      (is (= :found (:members (run {:type :web :adapter :playwright
                                    :config {:headless true :members :found}})))))
    (testing "no :members names the default, :current"
      (is (= :current pw-browser/default-members))
      (is (= :current (:members (run {:type :web :adapter :playwright
                                      :config {:headless true}}))))
      (is (= :current (:members (run {:type :web :adapter :playwright})))))
    (testing "the shape the doc used to show reaches nobody: the launch is asked for
              the default (and planning now refuses that config, above)"
      (is (= :current (:members (run {:type :web :adapter :playwright :members :found})))))))

;; -----------------------------------------------------------------------------
;; Every config we ship plans clean
;; -----------------------------------------------------------------------------

(defn- shipped-configs []
  (concat (fs/glob "examples" "*/sl/shiftlefter.edn")
          (fs/glob "test/fixtures" "**/shiftlefter.edn")
          ;; the sibling proofs repository, read in place when it is there
          (when (fs/exists? "../shiftlefter-proofs")
            (fs/glob "../shiftlefter-proofs" "*/sl/shiftlefter.edn"))))

(deftest every-shipped-config-has-only-known-interface-keys
  (let [paths (shipped-configs)]
    (is (<= 8 (count paths)) "the globs found the examples")
    (doseq [p paths
            :let [cfg (edn/read-string (slurp (str p)))
                  interfaces (:interfaces cfg)]
            :when (map? interfaces)]
      (is (empty? (->> (:errors (config/normalize {:interfaces interfaces} table))
                       (filter #(contains? #{:config/unknown-interface-key :config/unknown-adapter-opt
                                             :config/invalid-adapter-opts}
                                           (:type %)))
                       (mapv :message)))
          (str p)))))
