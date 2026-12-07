(ns shiftlefter.denials.driver-evidence-live-e2e-test
  "sl-7h2d (Tower's condition 3, 11-21): the evidence an aborted matrix
   session records reads a REAL WebDriver driver — etaoin keeps a
   babashka.process record under :process, which the first version of
   `session/driver-evidence` misread as a java.lang.Process (caught by the
   two-ChromeDriver experiment before it shipped). One headless launch
   through the adapter, read, closed by the adapter's own close. Gated on
   SHIFTLEFTER_LIVE_WEBDRIVER."
  (:require [clojure.test :refer [deftest is]]
            [shiftlefter.adapters.etaoin :as etaoin]
            [shiftlefter.capabilities.ctx :as cap]
            [shiftlefter.denials.result-view :as result-view]
            [shiftlefter.denials.session :as session]
            [shiftlefter.examples.e2e-helpers :as e2e]))

(deftest ^:e2e the-evidence-reads-a-real-etaoin-driver
  (if-not e2e/live?
    (is true "skipped: set SHIFTLEFTER_LIVE_WEBDRIVER=1")
    (let [{:keys [ok error]} (etaoin/create-browser {:headless true})]
      (is (nil? error) (pr-str error))
      (when ok
        (try
          (let [ctx (-> {}
                        (cap/assoc-capability :web (:browser ok) :ephemeral :admin)
                        (assoc-in [(cap/capability-key :web :admin) :cleanup-handle] ok))
                [ev & more] (session/driver-evidence ctx)]
            (is (nil? more) "one WebDriver capability, one entry")
            (is (= :web.admin (:capability ev)))
            (is (pos-int? (:driver-port ev)) (pr-str ev))
            (is (pos-int? (:driver-pid ev)) "the pid is read through etaoin's babashka record")
            (is (true? (:driver-alive? ev)) "the session's own ChromeDriver is running")
            (is (re-matches #"ChromeDriver on port \d+ \(pid \d+\) still running" (result-view/driver-text ev))))
          (finally (etaoin/close-browser ok)))))))
