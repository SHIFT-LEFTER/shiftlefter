(ns shiftlefter.webdriver.etaoin.quit-test
  "sl-hvi0 — `session/quit!` lets ChromeDriver remove the session's profile
   directory before it stops ChromeDriver. No browser: etaoin's calls are
   redefined and the 'profile directory' is a real temp directory that a
   fake ChromeDriver removes LATE, some time after the session delete has
   answered — the race the real one runs."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [etaoin.api :as eta]
            [shiftlefter.webdriver.etaoin.session :as session]))

(defn- profile! []
  (let [d (str (fs/create-temp-dir {:prefix "org.chromium.Chromium.scoped_dir."}))]
    (spit (str (fs/path d "Local State")) "{}")
    d))

(defn- run-quit
  "Quit a fake driver. `removes-after-ms` is how long after the session
   delete ANSWERS the fake ChromeDriver removes the directory (nil = never).
   → {:log [...] :err stderr :dir-at-stop? bool :threw e}"
  [dir {:keys [removes-after-ms delete-throws started-by-us? known-at-quit?]
        :or {started-by-us? true known-at-quit? true}}]
  (let [log (atom [])
        dir-at-stop (atom nil)
        driver (cond-> {:session "s"} started-by-us? (assoc :process ::ours))
        err (java.io.StringWriter.)
        thrown (atom nil)]
    (with-redefs [eta/disconnect-driver
                  (fn [d]
                    (swap! log conj :delete)
                    (when delete-throws (throw (ex-info "session delete failed" {})))
                    (when removes-after-ms
                      (future (Thread/sleep (long removes-after-ms)) (fs/delete-tree dir)))
                    (dissoc d :session))
                  eta/stop-driver
                  (fn [d]
                    (reset! dir-at-stop (fs/exists? dir))
                    (swap! log conj :stop)
                    d)
                  eta/quit (fn [_] (swap! log conj :eta-quit))
                  session/profile-dir-of (fn [_] (when known-at-quit? dir))]
      (binding [*err* err]
        (try (session/quit! driver)
             (catch Exception e (reset! thrown e)))))
    {:log @log :err (str err) :dir-at-stop? @dir-at-stop :threw @thrown}))

(deftest the-stop-waits-until-the-profile-directory-is-gone
  (let [dir (profile!)
        {:keys [log err dir-at-stop? threw]} (run-quit dir {:removes-after-ms 150})]
    (is (nil? threw))
    (is (= [:delete :stop] log))
    (is (false? dir-at-stop?) "ChromeDriver was stopped only AFTER the directory was gone")
    (is (= "" err) "nothing is said when the directory goes in time")))

(deftest expiry-stops-anyway-names-the-directory-and-does-not-fail
  (let [dir (profile!)]
    (try
      (let [t0 (System/nanoTime)
            {:keys [log err dir-at-stop? threw]}
            (binding [session/*profile-wait-ms* 200] (run-quit dir {:removes-after-ms nil}))
            ms (/ (- (System/nanoTime) t0) 1e6)]
        (is (nil? threw) "an expired wait is not an error")
        (is (= [:delete :stop] log))
        (is (true? dir-at-stop?) "stopped at the bound with the directory still there")
        (is (<= 200 ms 1500) (str "waited the bound, not for ever: " ms " ms"))
        (is (= 1 (count (str/split-lines err))) "exactly one stderr line")
        (is (str/includes? err dir) "which names the directory left behind")
        (is (str/includes? err "200 ms")))
      (finally (fs/delete-tree dir)))))

(deftest a-failed-session-delete-still-stops-the-process-and-does-not-wait
  (let [dir (profile!)]
    (try
      (let [t0 (System/nanoTime)
            {:keys [log threw]} (run-quit dir {:delete-throws true})
            ms (/ (- (System/nanoTime) t0) 1e6)]
        (is (= [:delete :stop] log) "the stop is in a finally")
        (is (some? threw) "and the delete's own error is what the caller sees")
        (is (< ms 1000) "no wait: the session did not end cleanly, nothing is being removed"))
      (finally (fs/delete-tree dir)))))

(deftest a-chromedriver-we-did-not-start-is-neither-waited-on-nor-stopped
  (let [dir (profile!)]
    (try
      (let [{:keys [log err]} (run-quit dir {:started-by-us? false})]
        (is (= [:eta-quit] log) "etaoin's own quit: session delete only, no process of ours to stop")
        (is (= "" err)))
      (finally (fs/delete-tree dir)))))

(deftest a-recorded-directory-is-used-without-asking-the-process-tree
  (let [dir (profile!)
        stopped-with-dir? (atom nil)]
    (with-redefs [eta/disconnect-driver (fn [d]
                                          (future (Thread/sleep 100) (fs/delete-tree dir))
                                          d)
                  eta/stop-driver (fn [d] (reset! stopped-with-dir? (fs/exists? dir)) d)
                  session/profile-dir-of (fn [_] (throw (ex-info "must not be asked" {})))]
      (session/quit! {:session "s" :process ::ours} {:profile-dir dir}))
    (is (false? @stopped-with-dir?))))

(deftest two-sessions-closing-at-once-each-wait-for-their-own-directory
  (testing "Tower's condition 4: a fast one does not release a slow one, and
            a slow one does not hold a fast one"
    (let [fast (profile!) slow (profile!)
          delay-of {fast 80 slow 500}
          stops (atom {})
          t0 (System/nanoTime)
          ms #(/ (- (System/nanoTime) t0) 1e6)]
      (with-redefs [eta/disconnect-driver
                    (fn [d]
                      (let [dir (:dir d)]
                        (future (Thread/sleep (long (delay-of dir))) (fs/delete-tree dir)))
                      d)
                    eta/stop-driver
                    (fn [d]
                      (swap! stops assoc (:dir d) {:at (ms)
                                                   :own-dir-there? (fs/exists? (:dir d))})
                      d)
                    session/profile-dir-of (fn [d] (:dir d))]
        (let [a (future (session/quit! {:session "a" :process ::ours :dir fast}))
              b (future (session/quit! {:session "b" :process ::ours :dir slow}))]
          @a @b))
      (is (false? (:own-dir-there? (@stops fast))))
      (is (false? (:own-dir-there? (@stops slow))))
      (is (< (:at (@stops fast)) 400) "the fast session did not wait for the slow one's directory")
      (is (>= (:at (@stops slow)) 500) "the slow session waited for its own"))))

(deftest only-chromedrivers-own-temporary-profiles-are-waited-for
  (testing "a directory the project chose is not ChromeDriver's to remove"
    (let [temp-profile-name? #'session/temp-profile-name?]
      (is (temp-profile-name? "/var/folders/x/T/org.chromium.Chromium.scoped_dir.abc123"))
      (is (temp-profile-name? "/tmp/.org.chromium.Chromium.Ab12Cd"))
      (is (temp-profile-name? "C:\\Users\\me\\AppData\\Local\\Temp\\scoped_dir1234_5678"))
      (is (not (temp-profile-name? "/Users/me/my-chrome-profile")))
      (is (not (temp-profile-name? "/tmp/shiftlefter-wardrobe/alice")))))
  (testing "no ChromeDriver process of ours: no directory, nothing looked at"
    (is (nil? (session/profile-dir-of {:session "s"})))))
