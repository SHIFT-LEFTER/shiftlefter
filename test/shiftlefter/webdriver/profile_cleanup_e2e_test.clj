(ns shiftlefter.webdriver.profile-cleanup-e2e-test
  "sl-hvi0 — closing a browser leaves no profile directory behind, on both
   backends.

   ChromeDriver makes a temporary profile directory for every session and
   removes it a few tens of milliseconds AFTER it answers the session
   delete. The WebDriver adapter used to stop ChromeDriver the moment that
   answer arrived, so every clean close left the directory in the system
   temp directory; 5445 of them filled a disk. Pinned here:

   - WebDriver: the session's own directory is known at start, exists while
     the browser is open, and is GONE when `close-browser` returns;
   - the same when the directory was not recorded at start and has to be
     read at close;
   - the best-effort path for a platform where it cannot be read at all;
   - Playwright: no new `playwright_chromiumdev_profile-*` directory
     survives a close.

   Gates: SHIFTLEFTER_LIVE_WEBDRIVER=1 and SHIFTLEFTER_LIVE_PLAYWRIGHT=1.
   Headless. No page is served; the browser opens about:blank."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.adapters.etaoin :as eta-adapter]
            [shiftlefter.adapters.playwright :as pw-adapter]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.examples.e2e-helpers :as h]
            [shiftlefter.webdriver.etaoin.session :as session]))

(defn- temp-names
  "Names in the system temp directory starting with `prefix` — a plain
   directory read."
  [prefix]
  (set (for [^java.io.File f (.listFiles (java.io.File. (System/getProperty "java.io.tmpdir")))
             :when (str/starts-with? (.getName f) prefix)]
         (.getName f))))

(deftest ^:e2e a-webdriver-close-leaves-no-profile-directory
  (if-not h/live?
    (is true "skipped: SHIFTLEFTER_LIVE_WEBDRIVER unset")
    (do
      (testing "the directory recorded at session start is gone when close returns"
        (dotimes [_ 3]
          (let [cap (:ok (eta-adapter/create-browser {:headless true}))
                dir (:profile-dir cap)]
            (bp/open-to! (:browser cap) "about:blank")
            (is (string? dir) "the session's profile directory was read from our own process tree")
            (is (fs/exists? dir) "and exists while the browser is open")
            (let [err (java.io.StringWriter.)
                  r (binding [*err* err] (eta-adapter/close-browser cap))]
              (is (= {:ok :closed} r))
              (is (not (fs/exists? dir)) (str "left behind: " dir))
              (is (= "" (str err)) "and the wait did not expire")))))
      (testing "not recorded at start (another caller's driver): read at close, same result"
        (let [cap (:ok (eta-adapter/create-browser {:headless true}))
              dir (:profile-dir cap)]
          (bp/open-to! (:browser cap) "about:blank")
          (is (= {:ok :closed} (eta-adapter/close-browser (dissoc cap :profile-dir))))
          (is (not (fs/exists? dir)) (str "left behind: " dir))))
      (testing "the directory cannot be read at all (a platform that hides
                process arguments): wait for the browser to exit, then a
                fixed pause — best effort, and on this machine enough"
        (let [cap (:ok (eta-adapter/create-browser {:headless true}))
              dir (:profile-dir cap)]
          (bp/open-to! (:browser cap) "about:blank")
          (with-redefs [session/profile-dir-of (constantly nil)]
            (is (= {:ok :closed} (eta-adapter/close-browser (dissoc cap :profile-dir)))))
          (is (not (fs/exists? dir)) (str "left behind: " dir)))))))

(deftest ^:e2e a-playwright-close-leaves-no-profile-directory
  (if-not h/live-playwright?
    (is true "skipped: SHIFTLEFTER_LIVE_PLAYWRIGHT unset")
    (let [before (temp-names "playwright_chromiumdev_profile-")]
      (dotimes [_ 3]
        (let [cap (:ok (pw-adapter/create-browser {:headless true}))]
          (bp/open-to! (:browser cap) "about:blank")
          (is (= {:ok :closed} (pw-adapter/close-browser cap)))))
      (is (= #{} (set (remove before (temp-names "playwright_chromiumdev_profile-"))))
          "no profile directory made by these sessions is left"))))
