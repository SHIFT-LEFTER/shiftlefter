(ns shiftlefter.examples.e2e-helpers-test
  "sl-eo0v: the live helper fails with the browser's own start error, never
   by handing a nil browser to `open-to!` (the log then named the protocol,
   not the reason). Runs in the unit suite: the create is stubbed."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [shiftlefter.adapters.playwright :as pw-adapter]
            [shiftlefter.examples.e2e-helpers :as h]))

(deftest a-browser-that-does-not-start-says-why
  (let [called (atom false)
        e (with-redefs [pw-adapter/create-browser
                        (fn [_] {:error {:type :browser/launch-failed
                                         :message "Executable doesn't exist at /x/chrome-headless-shell"}})]
            (try (h/run-against* {:intents-dir "test/fixtures/playground/intents" :pages [] :path "/"
                                  :adapter :playwright}
                                 (fn [_] (reset! called true)))
                 nil
                 (catch clojure.lang.ExceptionInfo e e)))]
    (is (some? e))
    (is (= :e2e/browser-did-not-start (:type (ex-data e))))
    (is (str/includes? (ex-message e) "the playwright browser did not start: Executable doesn't exist at /x/chrome-headless-shell")
        (ex-message e))
    (is (not @called) "the body never runs on no browser")))
