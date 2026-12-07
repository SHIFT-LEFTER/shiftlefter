(ns ^:e2e shiftlefter.webdriver.playwright.channel-live-e2e-test
  "sl-3lq4 (Warden 0.5.8), live: `:adapter-opts {:channel \"chrome\"}`
   makes Playwright drive the INSTALLED Google Chrome, headless, not its
   bundled Chromium. Proof: a browser process this JVM started runs the
   Google Chrome app's binary, and a fixture page opens in it. Headless,
   Google Chrome only (Tower's condition). Gated on
   SHIFTLEFTER_LIVE_PLAYWRIGHT=1."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is]]
            [shiftlefter.adapters.playwright :as pw-adapter]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.costume.custody :as custody]
            [shiftlefter.demo.fixture.frames]
            [shiftlefter.demo.fixture.handler :as fh]
            [shiftlefter.demo.fixture.server :as srv]
            [shiftlefter.examples.e2e-helpers :as h]))

(def ^:private google-chrome "/Google Chrome.app/Contents/MacOS/Google Chrome")

(defn- descendants*
  "[pid command-line] for this JVM's descendant processes — the only
   processes this test ever reads (it never looks a process up by name)."
  []
  (keep (fn [^java.lang.ProcessHandle h]
          (when-let [cl (custody/process-command-line (.pid h))] [(.pid h) cl]))
        (iterator-seq (.iterator (.descendants (java.lang.ProcessHandle/current))))))

(defn- gone-within? [pids ms]
  (let [deadline (+ (System/currentTimeMillis) ms)]
    (loop []
      (cond (not-any? custody/process-alive? pids) true
            (> (System/currentTimeMillis) deadline) false
            :else (do (Thread/sleep 100) (recur))))))

(deftest ^:e2e channel-chrome-drives-the-installed-google-chrome-headless
  (if-not h/live-playwright?
    (is true "skipped — SHIFTLEFTER_LIVE_PLAYWRIGHT not set")
    (let [{:keys [server port]} (srv/start-server (fh/build-handler {:pages [:frames]}))]
      (try
        (let [r (pw-adapter/create-browser {:headless true :adapter-opts {:channel "chrome"}})
              b (get-in r [:ok :browser])]
          (is (some? b) (pr-str (:error r)))
          (when b
            (let [started (filter #(str/includes? (second %) google-chrome) (descendants*))
                  mains (remove #(str/includes? (second %) "--type=") started)]
              (try
                (is (seq mains) "a browser this JVM started is the installed Google Chrome")
                (is (every? #(str/includes? (second %) "--headless") mains) "headless")
                (is (every? #(re-find #"--user-data-dir=\S*playwright_chromiumdev_profile-" (second %)) mains)
                    "its own temp profile, never the person's Chrome profile")
                (is (not-any? #(re-find #"ms-playwright/chromium" (second %)) (descendants*))
                    "not the bundled Chromium")
                (bp/open-to! b (str "http://127.0.0.1:" port "/frames"))
                (is (str/includes? (str (bp/get-text b {:q {:css "#top"}})) "Top") "a page opens in it")
                (finally (pw-adapter/close-browser (:ok r))))
              (is (gone-within? (map first started) 10000)
                  "every Google Chrome process this run started is gone after Playwright's close"))))
        (finally (srv/stop-server server))))))
