(ns shiftlefter.env-sig-test
  "sl-27gf (Warden A34): the warm daemon's environment signature must not
   count per-pane / per-window terminal ids, or two panes (a person and an
   agent, or two agents) alternating `sl` calls in one project each find the
   daemon stale and respawn it. The signature is bin/sl's `env_sig`; this
   test extracts that function (with its exclusion regex and `sha_hex`)
   from the script itself and runs it under `env -i` with controlled
   environments — the real code, no daemon spawned."
  (:require [clojure.java.shell :as shell]
            [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]))

(def ^:private script
  "ENV_SIG_EXCLUDE, sha_hex and env_sig, cut from bin/sl."
  (delay
    (let [lines (str/split-lines (slurp "bin/sl"))
          fn-body (fn [head]
                    (let [start (first (keep-indexed #(when (str/starts-with? %2 head) %1) lines))]
                      (assert start (str head " not found in bin/sl"))
                      (str/join "\n" (take (inc (count (take-while #(not= "}" %) (drop start lines))))
                                           (drop start lines)))))
          exclude (first (filter #(str/starts-with? % "ENV_SIG_EXCLUDE=") lines))]
      (assert exclude "ENV_SIG_EXCLUDE not found in bin/sl")
      (str/join "\n" [exclude (fn-body "sha_hex()") (fn-body "env_sig()") "env_sig"]))))

(def ^:private base
  {"PATH" "/usr/bin:/bin" "HOME" "/home/u" "TERM" "xterm-256color" "LANG" "en_US.UTF-8"})

(defn- sig
  "The digest bin/sl's env_sig computes in exactly the environment `env`."
  [env]
  (let [{:keys [exit out err]} (apply shell/sh "env" "-i"
                                      (concat (map (fn [[k v]] (str k "=" v)) env)
                                              ["/bin/bash" "-c" @script]))]
    (assert (zero? exit) err)
    (str/trim out)))

(def ^:private per-pane
  "One value per terminal or agent each pane differs by."
  {"TERM_SESSION_ID" "w0t0p0:A" "ITERM_SESSION_ID" "w0t1p0:B" "WINDOWID" "123" "TMUX_PANE" "%3"
   "GHOSTTY_SURFACE_ID" "0x7f8a" "KITTY_WINDOW_ID" "4" "KITTY_PID" "9911"
   "KITTY_LISTEN_ON" "unix:/tmp/kitty-9911" "WEZTERM_PANE" "7"
   "WEZTERM_UNIX_SOCKET" "/run/user/501/wezterm/gui-sock-1"
   "VSCODE_GIT_IPC_HANDLE" "/tmp/vscode-git-1.sock" "VSCODE_IPC_HOOK_CLI" "/tmp/vscode-ipc-1.sock"
   "CLAUDE_CODE_SESSION_ID" "b527300c" "STY" "1.pts-0" "SHLVL" "2" "COLUMNS" "80" "LINES" "24"})

(defn- other-pane [m]
  (into {} (map (fn [[k v]] [k (str v "-other")])) m))

(deftest per-pane-ids-do-not-make-the-daemon-stale
  (testing "two panes that differ only in their per-pane ids sign alike"
    (is (= (sig base) (sig (merge base per-pane)) (sig (merge base (other-pane per-pane))))))
  (testing "each id on its own"
    (doseq [[k v] per-pane]
      (is (= (sig base) (sig (assoc base k v))) (str k " must not count")))))

(deftest what-the-daemon-runs-with-still-counts
  (doseq [[k v] {"PATH" "/opt/bin:/usr/bin" "TERM" "dumb" "SHIFTLEFTER_LIVE_WEBDRIVER" "1"
                 "TMUX" "/tmp/tmux-501/default,1,0" "CONDUIT_SEED" "42"
                 "AWS_SESSION_TOKEN" "secret" "LC_ALL" "C"}]
    (testing k
      (is (not= (sig base) (sig (assoc base k v))) (str k " must count")))))
