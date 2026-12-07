(ns shiftlefter.stepdefs.failed-look-test
  "sl-b2fz, condition 1 of Tower's GO: the WebDriver adapter's `visible?`
   no longer reads a failure as \"not visible\", and that reaches ordinary
   steps. `should not see` on a look whose transport threw — or whose
   driver answered anything but \"no such element\" — ENDS IN AN ERROR,
   never a pass. The real etaoin adapter and the real stepdefs run; only
   etaoin's HTTP calls are redefined. No browser."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [etaoin.api :as eta]
            [shiftlefter.browser.errors :as browser-errors]
            [shiftlefter.capabilities.ctx :as cap]
            [shiftlefter.intent.state :as intent-state]
            [shiftlefter.stepengine.exec.step-loop :as step-loop]
            [shiftlefter.stepengine.bind :as bind]
            [shiftlefter.stepengine.bindings :as bindings]
            [shiftlefter.stepengine.registry :as registry]
            [shiftlefter.webdriver.etaoin.browser :as eb]))

(use-fixtures :once
  (fn [f]
    (registry/clear-registry!)
    (require 'shiftlefter.stepdefs.browser :reload)
    (f)))

(defn- invoke-step
  "Invoke the stepdef `text` binds (browser_test's helper, repeated)."
  [text ctx]
  (let [stepdef (first (filter #(re-matches (:pattern %) text) (registry/all-stepdefs)))
        matcher (re-matcher (:pattern stepdef) text)
        _ (.matches matcher)
        raw (mapv #(.group matcher %) (range 1 (inc (.groupCount matcher))))
        kinds (bind/default-slot-kinds (:metadata stepdef) (count raw))
        captures (:ok (bindings/normalize-captures raw kinds ctx))
        args (if (= (:arity stepdef) (inc (count captures))) (into [ctx] captures) captures)]
    (apply (:fn stepdef) args)))

(defn- ctx []
  (-> (cap/assoc-capability {} :web (eb/make-etaoin-browser {:session "s"}) :ephemeral :alice)
      (cap/assoc-run-interfaces {:web {:type :web :adapter :etaoin
                                       :config {:timing {:deadline-ms 200 :interval-ms 20}}}})))

(def ^:private transport
  (ex-info "throw+: transport" {:type :etaoin/http-ex :method :post :path "session/s/elements"}
           (java.net.ConnectException. "Connection refused")))

(defn- driver-says [code]
  (ex-info (str "throw+: " code) {:type :etaoin/http-error :response {:value {:error code :message code}}}))

(defn- outcome [f]
  (try (f) :passed (catch Throwable t t)))

(deftest should-not-see-on-a-failed-look-is-an-error-never-a-pass
  (testing "the transport threw on the find"
    (with-redefs [eta/query-all (fn [_ _] (throw transport))]
      (let [r (outcome #(invoke-step ":alice should not see {:css \"#banner\"}" (ctx)))]
        (is (not= :passed r) "a failed look is never the absence the step asserts")
        ;; sl-y10f: the CLASS, not the type — the type alone held while the
        ;; step left unclassified (FAILED, exit 1) where `should see` is
        ;; unobserved (exit 4)
        (is (= :observation (:error/class (ex-data r))) (pr-str r))
        (is (str/starts-with? (ex-message r) "Driver unreachable: ") (ex-message r))
        (is (browser-errors/observation-error? (ex-cause r)) "the transport's own error is the cause"))))
  (testing "the transport threw on the read of the element it found"
    (with-redefs [eta/query-all (fn [_ _] ["e1"])
                  eta/displayed-el? (fn [_ _] (throw transport))]
      (let [r (outcome #(invoke-step ":alice should not see {:css \"#banner\"}" (ctx)))]
        (is (not= :passed r))
        (is (= :observation (:error/class (ex-data r))) (pr-str r)))))
  (testing "the driver answered that the session is gone"
    (with-redefs [eta/query-all (fn [_ _] (throw (driver-says "invalid session id")))]
      (let [r (outcome #(invoke-step ":alice should not see {:css \"#banner\"}" (ctx)))]
        (is (not= :passed r))
        (is (= "invalid session id" (browser-errors/webdriver-error-code r)) (pr-str r))
        (is (nil? (:error/class (ex-data r))) "the driver ANSWERED: not the transport's no-answer edge"))))
  (testing "absence still passes: the driver's own no-such-element"
    (with-redefs [eta/query-all (fn [_ _] [])
                  eta/query (fn [_ _] (throw (driver-says "no such element")))]
      (is (= :passed (outcome #(invoke-step ":alice should not see {:css \"#banner\"}" (ctx)))))))
  (testing "and an element that is there but hidden passes too"
    (with-redefs [eta/query-all (fn [_ _] ["e1"])
                  eta/displayed-el? (fn [_ _] false)]
      (is (= :passed (outcome #(invoke-step ":alice should not see {:css \"#banner\"}" (ctx))))))))

(deftest should-see-on-a-failed-look-fails-and-names-the-failure
  (testing "the positive step fails either way; it now fails with the transport's error, not 'not visible'"
    (with-redefs [eta/query-all (fn [_ _] (throw transport))]
      (let [r (outcome #(invoke-step ":alice should see {:css \"#banner\"}" (ctx)))]
        (is (instance? Throwable r))
        (is (= :observation (:error/class (ex-data r))) "the step names the transport edge: exit 4, not a verdict")
        (is (browser-errors/observation-error? r))))))

(deftest should-not-see-on-a-dead-driver-reaches-the-runner-unobserved
  ;; sl-y10f: the step loop stamps the thrown class on the step's error —
  ;; :observation is the exit-4 class, as under `should see`
  (with-redefs [eta/query-all (fn [_ _] (throw transport))]
    (doseq [text [":alice should not see {:css \"#banner\"}"
                  ":alice should see {:css \"#banner\"}"]]
      (testing text
        (let [r (#'step-loop/apply-step-fn (fn [] (invoke-step text (ctx))) [] {})]
          (is (= :failed (:status r)))
          (is (= :observation (get-in r [:error :error/class])) (pr-str (:error r))))))))

(deftest should-not-see-a-zero-index-is-an-error-never-absence
  ;; sl-zg4q: three posts on the page; `[0]` used to read as absence and
  ;; pass. Planning refuses it first; this is the run-time backstop, for a
  ;; ref no plan saw (a project's own stepdef).
  (let [dir (str (fs/create-temp-dir {:prefix "sl-zero-index-"}))]
    (try
      (spit (str (fs/path dir "feed.edn"))
            "{:intent \"Feed\" :elements {:post {:bindings {:web {:css \"article.post\"}}}}}")
      (intent-state/reload-intents! dir)
      (with-redefs [eta/query-all (fn [_ _] ["e1" "e2" "e3"])
                    eta/displayed-el? (fn [_ _] true)]
        (doseq [ref ["Feed.post[0]" "Feed.post[-0]"]]
          (testing ref
            (let [r (outcome #(invoke-step (str ":alice should not see " ref) (ctx)))]
              (is (not= :passed r) "an invalid index is never the absence the step asserts")
              (is (str/includes? (str (ex-message r) (pr-str (ex-data r))) "intent indices are 1-based")
                  (pr-str r)))))
        (testing "control: [1] is visible, so the negation fails on the answer"
          (let [r (outcome #(invoke-step ":alice should not see Feed.post[1]" (ctx)))]
            (is (= :assertion (:error/class (ex-data r))) (pr-str r)))))
      (finally
        (intent-state/clear-intents!)
        (fs/delete-tree dir)))))
