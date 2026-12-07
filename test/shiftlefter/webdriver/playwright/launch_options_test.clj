(ns shiftlefter.webdriver.playwright.launch-options-test
  "sl-3lq4 (Warden 0.5.8), without a browser: `:channel` in Playwright
   `:adapter-opts` reaches LaunchOptions (it was documented and dropped),
   and a channel the launch cannot use is refused before anything starts.
   The live case is webdriver/playwright/channel_live_e2e_test."
  (:require [clojure.test :refer [deftest is testing]]
            [shiftlefter.adapters.playwright :as pw-adapter]
            [shiftlefter.webdriver.playwright.browser :as pwb]))

(deftest launch-options-carry-headless-and-the-channel
  (testing "a channel"
    (let [o (pwb/launch-options {:headless true :channel "chrome"})]
      (is (= "chrome" (.-channel o)))
      (is (= true (.-headless o)))))
  (testing "no channel: Playwright's bundled Chromium, headless by default"
    (let [o (pwb/launch-options {})]
      (is (nil? (.-channel o)))
      (is (= true (.-headless o))))))

(deftest a-channel-the-launch-cannot-use-is-refused-before-launch
  (with-redefs [pwb/launch-playwright-browser (fn [_] (throw (ex-info "must not launch" {})))]
    (doseq [[why opts] [["not chromium" {:browser-type :firefox :channel "chrome"}]
                        ["not a string" {:channel :chrome}]]]
      (testing why
        (let [r (pw-adapter/create-browser {:headless true :adapter-opts opts})]
          (is (= :adapter/create-failed (get-in r [:error :type])))
          (is (re-find #":channel" (str (get-in r [:error :message])))))))))
