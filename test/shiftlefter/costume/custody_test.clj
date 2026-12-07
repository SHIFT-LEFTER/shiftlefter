(ns shiftlefter.costume.custody-test
  "Costume custody (sl-3j7c, slice 3): process facts, identity, who opened
   a costume's browser, and the cross-process worn-by lock. No browser."
  (:require [babashka.fs :as fs]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing use-fixtures]]
            [shiftlefter.browser.chrome :as chrome]
            [shiftlefter.costume.custody :as custody]
            [shiftlefter.costume.wardrobe :as wardrobe]))

(defn- with-temp-wardrobe [f]
  (let [dir (str (fs/create-temp-dir {:prefix "sl-custody-test-"}))]
    (try
      (with-redefs [wardrobe/wardrobe-dir (constantly dir)]
        (custody/end-run!)
        (f))
      (finally
        (custody/end-run!)
        (fs/delete-tree dir)))))

(use-fixtures :each with-temp-wardrobe)

;; -----------------------------------------------------------------------------
;; Process facts (P4: ps is the main path; ProcessHandle the fallback)
;; -----------------------------------------------------------------------------

(deftest the-command-line-of-this-jvm-reads-through-both-paths
  (let [pid (.pid (java.lang.ProcessHandle/current))]
    (testing "ps, the main path"
      (is (str/includes? (str (custody/ps-command-line pid)) "java")))
    (testing "ProcessHandle, the fallback"
      (is (str/includes? (str (custody/handle-command-line pid)) "java")))
    (testing "process-command-line takes ps first"
      (with-redefs [custody/ps-command-line (constantly "from-ps")
                    custody/handle-command-line (constantly "from-handle")]
        (is (= "from-ps" (custody/process-command-line pid)))))
    (testing "and falls back when ps reads nothing"
      (with-redefs [custody/ps-command-line (constantly nil)
                    custody/handle-command-line (constantly "from-handle")]
        (is (= "from-handle" (custody/process-command-line pid)))))
    (testing "a gone process has no command line"
      (is (nil? (custody/ps-command-line 999999999))))))

(deftest process-start-times-and-liveness
  (let [pid (.pid (java.lang.ProcessHandle/current))]
    (is (some? (custody/process-started-at pid)))
    (is (custody/process-alive? pid))
    (is (not (custody/process-alive? 999999999)))
    (is (nil? (custody/process-started-at 999999999)))))

;; -----------------------------------------------------------------------------
;; Identity
;; -----------------------------------------------------------------------------

(deftest names-profile-matches-the-whole-argument
  (is (custody/names-profile? "chrome --user-data-dir=/w/a/chrome-profile --no-first-run" "/w/a/chrome-profile"))
  (is (custody/names-profile? "chrome --user-data-dir=/w/a/chrome-profile" "/w/a/chrome-profile"))
  (is (not (custody/names-profile? "chrome --user-data-dir=/w/a/chrome-profile-2" "/w/a/chrome-profile")) "not a prefix")
  (is (not (custody/names-profile? "chrome --user-data-dir=/w/ab/chrome-profile" "/w/a/chrome-profile")))
  (is (not (custody/names-profile? nil "/w/a/chrome-profile"))))

(def meta* {:debug-port 51234 :chrome-pid 111 :user-data-dir "/w/a/chrome-profile"})

(deftest browser-identity-cases
  (testing "nothing on the port"
    (with-redefs [chrome/port-listener-pids (constantly [])
                  chrome/probe-cdp (constantly {:status :dead})]
      (is (= {:status :none} (custody/browser-identity meta*)))))
  (testing "CDP answers but the owner cannot be read"
    (with-redefs [chrome/port-listener-pids (constantly [])
                  chrome/probe-cdp (constantly {:status :alive})]
      (is (= {:status :unknown :why :no-lsof} (custody/browser-identity meta*)))))
  (testing "the owner runs on this costume's profile"
    (with-redefs [chrome/port-listener-pids (constantly [222])
                  custody/process-command-line (constantly "Chrome --user-data-dir=/w/a/chrome-profile")
                  custody/process-started-at (constantly "T1")]
      (is (= {:status :ours :pid 222 :started-at "T1"} (custody/browser-identity meta*)))))
  (testing "somebody else's process holds the port"
    (with-redefs [chrome/port-listener-pids (constantly [333])
                  custody/process-command-line (constantly "Chrome --remote-debugging-port=51234")]
      (is (= {:status :stranger :pid 333} (custody/browser-identity meta*))))))

;; sl-2vvx: every listener on the port number is read, not the first.
;; sl-7zno (b): an unreadable command line is unknown, never a stranger,
;; and a profile path spelled another way is still this costume's.

(deftest identity-reads-every-listener-on-the-port
  (testing "this costume's browser listed second, after another address's listener"
    (with-redefs [chrome/port-listener-pids (constantly [999 222])
                  custody/process-command-line {999 "node server.js --port=51234"
                                                222 "Chrome --user-data-dir=/w/a/chrome-profile"}
                  custody/process-started-at (constantly "T1")]
      (is (= {:status :ours :pid 222 :started-at "T1"} (custody/browser-identity meta*)))))
  (testing "a stranger and a listener whose command line cannot be read: unknown"
    (with-redefs [chrome/port-listener-pids (constantly [333 444])
                  custody/process-command-line {333 "node server.js"}]
      (is (= {:status :unknown :why :command-line-unreadable :pid 444}
             (custody/browser-identity meta*))))))

(deftest an-unreadable-command-line-is-unknown-not-a-stranger
  (with-redefs [chrome/port-listener-pids (constantly [222])
                custody/process-command-line (constantly nil)]
    (is (= {:status :unknown :why :command-line-unreadable :pid 222}
           (custody/browser-identity meta*)))))

(deftest a-profile-path-spelled-another-way-is-still-this-costumes
  (let [root (fs/canonicalize (fs/create-temp-dir {:prefix "sl-custody-spell-"}))
        profile (str (fs/path root "w" "a b" "chrome-profile"))
        link (str (fs/path root "link"))]
    (try
      (fs/create-dirs profile)
      (fs/create-sym-link link (fs/path root "w"))
      (doseq [spelled [(str profile "/")
                       (str root "/w/./a b/chrome-profile")
                       (str root "/w/x/../a b/chrome-profile")
                       (str link "/a b/chrome-profile")]]
        (with-redefs [chrome/port-listener-pids (constantly [222])
                      custody/process-command-line (constantly (str "Chrome --user-data-dir=" spelled " --no-first-run"))
                      custody/process-started-at (constantly "T1")]
          (is (= :ours (:status (custody/browser-identity (assoc meta* :user-data-dir profile)))) spelled)))
      (testing "another folder, and a relative spelling, are not"
        (is (not (custody/names-profile? (str "Chrome --user-data-dir=" root "/w/a b/chrome-profile-2") profile)))
        (is (not (custody/names-profile? "Chrome --user-data-dir=chrome-profile" profile))))
      (finally (fs/delete-tree root)))))

;; -----------------------------------------------------------------------------
;; Who opened it
;; -----------------------------------------------------------------------------

(deftest opened-by-trusts-the-record-only-while-it-describes-the-browser
  (let [hand {:by :hand :via "sl costume launch" :at "T0"}
        m (assoc meta* :chrome-started-at "T1" :open-for hand)]
    (is (= hand (custody/opened-by m {:pid 111 :started-at "T1"})))
    (is (= :hand (:by (custody/opened-by (assoc m :open-for {:by :run :run-id "r"}) {:pid 111 :started-at "T2"})))
        "another start time: opened outside the records, so by hand")
    (is (= "a launch outside ShiftLefter's records"
           (:via (custody/opened-by m {:pid 999 :started-at "T1"}))))
    (is (= "a launch from before custody was recorded"
           (:via (custody/opened-by (dissoc m :chrome-started-at :open-for) {:pid 111 :started-at "T1"}))))))

(deftest describe-opener-names-the-door-and-the-time
  (is (= "by hand (sl costume launch, 2026-11-19T14:02:11Z)"
         (custody/describe-opener {:by :hand :via "sl costume launch" :at "2026-11-19T14:02:11Z"})))
  (is (= "by run abc at T" (custody/describe-opener {:by :run :run-id "abc" :at "T"})))
  (is (= "by hand, handed over to runs (sl costume hand-over, T)"
         (custody/describe-opener {:by :handed-over :via "sl costume hand-over" :at "T"}))))

(deftest handed-over-is-its-own-record-and-survives-while-it-describes-the-browser
  (let [h (custody/handed-over "sl costume hand-over")]
    (is (= {:by :handed-over :via "sl costume hand-over"} (select-keys h [:by :via])))
    (is (some? (:at h)))
    (is (= h (custody/opened-by (assoc meta* :chrome-started-at "T1" :open-for h)
                                {:pid 111 :started-at "T1"})))))

;; -----------------------------------------------------------------------------
;; The worn-by lock
;; -----------------------------------------------------------------------------

(defn- start-sleeper ^Process []
  (.start (ProcessBuilder. ^java.util.List ["sleep" "30"])))

(deftest outside-a-run-the-lock-is-not-taken
  (fs/create-dirs (wardrobe/costume-dir :a))
  (is (= {:ok :no-run} (custody/acquire! :a)))
  (is (nil? (custody/read-lock :a))))

(deftest a-run-takes-the-lock-reuses-it-and-releases-it-at-its-end
  (fs/create-dirs (wardrobe/costume-dir :a))
  (custody/begin-run! "run-1" #{})
  (is (= {:ok :held} (custody/acquire! :a)))
  (let [l (custody/read-lock :a)]
    (is (= "run-1" (:run-id l)))
    (is (= (.pid (java.lang.ProcessHandle/current)) (:pid l)))
    (is (some? (:pid-started-at l))))
  (is (= {:ok :held} (custody/acquire! :a)) "the same run again: already held")
  (is (nil? (custody/live-holder :a)) "the run in flight is not a foreign holder")
  (custody/end-run!)
  (is (nil? (custody/read-lock :a)) "released at the run's end"))

(deftest a-live-holder-in-another-process-refuses-a-second-wearer
  (fs/create-dirs (wardrobe/costume-dir :a))
  (let [p (start-sleeper)]
    (try
      (spit (str (wardrobe/costume-dir :a) "/worn-by.edn")
            (pr-str {:run-id "other" :pid (.pid p) :pid-started-at (custody/process-started-at (.pid p)) :since "T"}))
      (custody/begin-run! "run-2" #{})
      (let [r (custody/acquire! :a)]
        (is (= :costume/worn-by-another (get-in r [:error :type])))
        (is (str/includes? (get-in r [:error :message]) (str "run other (pid " (.pid p)))))
      (custody/end-run!)
      (is (= "other" (:run-id (custody/live-holder :a))) "the REPL sees the live holder")
      (is (some? (custody/read-lock :a)) "a refused run does not remove another's lock")
      (finally (.destroyForcibly p)))))

(deftest a-dead-owners-lock-is-taken-over-with-a-notice
  (fs/create-dirs (wardrobe/costume-dir :a))
  (let [p (start-sleeper)
        pid (.pid p)
        started (custody/process-started-at pid)
        lock (str (wardrobe/costume-dir :a) "/worn-by.edn")]
    (.destroyForcibly p)
    (.waitFor p)
    (testing "the pid is gone"
      (spit lock (pr-str {:run-id "dead" :pid pid :pid-started-at started}))
      (custody/begin-run! "run-3" #{})
      (let [err (java.io.StringWriter.)
            r (binding [*err* err] (custody/acquire! :a))]
        (is (= :taken-over (:ok r)))
        (is (str/includes? (str err) "no longer running; taking it over"))
        (is (= "run-3" (:run-id (custody/read-lock :a)))))
      (custody/end-run!))
    (testing "the pid lives on as another process (a different start time)"
      (let [me (.pid (java.lang.ProcessHandle/current))]
        (spit lock (pr-str {:run-id "old" :pid me :pid-started-at "1999-01-01T00:00:00Z"}))
        (custody/begin-run! "run-4" #{})
        (is (= :taken-over (:ok (binding [*err* (java.io.StringWriter.)] (custody/acquire! :a)))))
        (custody/end-run!)))
    (testing "this JVM, but a run it is not running (the daemon case)"
      (spit lock (pr-str (merge (custody/own-process) {:run-id "finished-run"})))
      (custody/begin-run! "run-5" #{})
      (is (= :taken-over (:ok (binding [*err* (java.io.StringWriter.)] (custody/acquire! :a)))))
      (custody/end-run!))))

(deftest take-costume-names-are-normalized
  (custody/begin-run! "r" #{"alice" :bob})
  (is (custody/taking? :alice))
  (is (custody/taking? "bob"))
  (is (not (custody/taking? :carol))))

(deftest two-runs-taking-over-one-dead-lock-cannot-both-hold-it
  ;; Tower F1: A and B both read the same dead owner. A takes it over and
  ;; creates its own lock; B, acting on its stale reading, must not remove
  ;; A's fresh lock.
  (fs/create-dirs (wardrobe/costume-dir :a))
  (let [lock (str (wardrobe/costume-dir :a) "/worn-by.edn")
        dead (pr-str {:run-id "dead" :pid 999999999 :pid-started-at "T0"})
        fresh (pr-str {:run-id "A" :pid 1 :pid-started-at "T1"})]
    (spit lock dead)
    ;; both read `dead`; A moves first
    (is (= :taken (custody/take-over-stale! :a dead)) "A takes the dead lock")
    (spit lock fresh)                                    ; A creates its own
    (is (= :changed (custody/take-over-stale! :a dead)) "B's stale reading no longer matches")
    (is (= fresh (slurp lock)) "A's fresh lock is put back untouched")
    (is (empty? (filter #(str/includes? (str (fs/file-name %)) ".stale.")
                        (fs/list-dir (wardrobe/costume-dir :a))))
        "nothing set aside is left behind")
    (testing "nothing to move"
      (fs/delete lock)
      (is (= :gone (custody/take-over-stale! :a dead))))))

(deftest acquire-after-losing-a-takeover-race-refuses-on-the-live-winner
  (fs/create-dirs (wardrobe/costume-dir :a))
  (let [lock (str (wardrobe/costume-dir :a) "/worn-by.edn")
        p (.start (ProcessBuilder. ^java.util.List ["sleep" "30"]))]
    (try
      (spit lock (pr-str {:run-id "dead" :pid 999999999 :pid-started-at "T0"}))
      (custody/begin-run! "B" #{})
      ;; A wins between B's read and B's move: B's move finds A's lock.
      (let [winner (pr-str {:run-id "A" :pid (.pid p) :pid-started-at (custody/process-started-at (.pid p))})
            real custody/take-over-stale!]
        (with-redefs [custody/take-over-stale! (fn [n text] (spit lock winner) (real n text))]
          (let [r (custody/acquire! :a)]
            (is (= :costume/worn-by-another (get-in r [:error :type])) (pr-str r))
            (is (= winner (slurp lock)) "A still holds it"))))
      (finally (custody/end-run!) (.destroyForcibly p)))))
