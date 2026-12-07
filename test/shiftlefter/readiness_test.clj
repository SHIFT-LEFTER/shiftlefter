(ns shiftlefter.readiness-test
  "sl-xiur: a readiness helper that dials every address of a hostname. The
   servers here bind ONE loopback family on purpose — the Conduit F8 shape
   (`ng serve` on [::1] only) — and the helper must find them either way."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [org.httpkit.server :as http]
            [shiftlefter.readiness :as ready]))

(defn- unlistened-port
  "A port nothing listens on: bind 0, read the number, close."
  []
  (with-open [s (java.net.ServerSocket. 0 1 (java.net.InetAddress/getByName "127.0.0.1"))]
    (.getLocalPort s)))

(defn- with-server-on
  "http-kit bound to `ip` only, on an ephemeral port; (f port). Returns
   ::no-family when the machine cannot bind that family at all."
  [ip f]
  (let [server (try (http/run-server (fn [_] {:status 200 :body "ok"})
                                     {:ip ip :port 0 :legacy-return-value? false})
                    (catch Exception _ nil))]
    (if-not server
      ::no-family
      (try (f (http/server-port server))
           (finally (http/server-stop! server))))))

(defn- reserve-v4
  "sl-9zam: hold 127.0.0.1:`port` with a socket that is BOUND but neither
   connected nor listening, so a dial there never connects and no other
   process can listen on that address meanwhile. On macOS such a dial is
   not refused but TIMES OUT, so each wait-for pass spends one
   `:connect-timeout-ms` on 127.0.0.1 before it dials ::1 (Tower, 11-21);
   the test's 5 s deadline allows for that. The
   IPv4 and IPv6 port spaces are separate, so a stranger on 127.0.0.1 at
   the ::1 server's port would otherwise answer the IPv4-first dial. nil
   when the address is already taken."
  [port]
  (let [s (java.net.Socket.)]
    (try (.setReuseAddress s false)
         (.bind s (java.net.InetSocketAddress. "127.0.0.1" (int port)))
         s
         (catch java.io.IOException _ (.close s) nil))))

(defn- with-v6-only-server
  "http-kit on ::1 only, with 127.0.0.1 at the same port held by
   `reserve-v4` for the whole of (f port); a port whose IPv4 twin is taken
   is given back and another tried, up to 5 times. ::no-family when the
   machine cannot bind ::1."
  [f]
  (loop [tries 5]
    (let [r (with-server-on "::1"
              (fn [port]
                (if-let [hold (reserve-v4 port)]
                  (try (f port) (finally (.close ^java.net.Socket hold)))
                  ::taken)))]
      (if (and (= ::taken r) (> tries 1))
        (recur (dec tries))
        r))))

(def ^:private both-families?
  (delay (let [fams (set (map class (ready/addresses "localhost")))]
           (and (contains? fams java.net.Inet4Address)
                (contains? fams java.net.Inet6Address)))))

(deftest parse-target-forms
  (is (= {:host "localhost" :port 4200} (dissoc (ready/parse-target "http://localhost:4200/x?y=1") :url)))
  (is (= {:host "::1" :port 3000} (dissoc (ready/parse-target "http://[::1]:3000") :url)))
  (is (= {:host "example.test" :port 443} (dissoc (ready/parse-target "https://example.test/") :url))
      "a URL without a port takes the scheme default")
  (is (= {:host "127.0.0.1" :port 9090} (ready/parse-target {:host "127.0.0.1" :port 9090})))
  (is (= {:host "::1" :port 9090} (ready/parse-target ["[::1]" 9090])) "brackets stripped")
  (testing "junk is a structured error, not an NPE later"
    (doseq [bad ["not a url" "mailto:x@y" {:host "" :port 1} {:host "h" :port 0} 42]]
      (is (thrown-with-msg? clojure.lang.ExceptionInfo #"bad target" (ready/parse-target bad))
          (pr-str bad))))
  ;; sl-bfmd (b): read by url-match's one address reader
  (testing "a host with an underscore (a docker-compose service name)"
    (is (= {:host "app_web" :port 4200 :url "http://app_web:4200/"}
           (ready/parse-target "http://app_web:4200/"))))
  (testing "userinfo is not the host"
    (is (= "h" (:host (ready/parse-target "http://u:p@h:81/")))))
  (testing "a scheme-less host:port says to add http://"
    (doseq [t ["localhost:4200" "localhost:4200/health"]]
      (is (thrown-with-msg? clojure.lang.ExceptionInfo
                            #"no scheme — add http:// \(\"http://localhost:4200"
                            (ready/parse-target t))
          t))))

(deftest literal-forms
  (is (= "127.0.0.1" (ready/literal (java.net.InetAddress/getByName "127.0.0.1"))))
  (is (= "[::1]" (ready/literal (java.net.InetAddress/getByName "::1")))
      "v6 literals come back bracketed, ready for a URL"))

(deftest finds-a-server-bound-to-ipv4-only
  (let [r (with-server-on "127.0.0.1"
            (fn [port]
              (ready/wait-for (str "http://localhost:" port "/health")
                              {:deadline-ms 5000 :interval-ms 50})))]
    (is (not= ::no-family r) "127.0.0.1 is always bindable")
    (is (= "127.0.0.1" (:address r)))
    ;; sl-bfmd (a), a deliberate change of this pin: the caller's URL comes
    ;; back unchanged (a host swapped in changed the TLS name, the Host
    ;; header and the browser origin); the literal is :address
    (is (= (str "http://localhost:" (:port r) "/health") (:url r)) "the caller's URL, unchanged")))

(deftest finds-a-server-bound-to-ipv6-only
  (if-not @both-families?
    (is true "skipped: localhost does not resolve to both families on this machine")
    (let [r (with-v6-only-server
              (fn [port]
                (ready/wait-for (str "http://localhost:" port "/")
                                {:deadline-ms 5000 :interval-ms 50})))]
      (is (not= ::taken r) "127.0.0.1 at the server's port was free on one of 5 ports")
      (if (= ::no-family r)
        (is true "skipped: no IPv6 loopback to bind")
        (do
          (is (= "::1" (:address r)) "the Conduit F8 case: only ::1 answers, and it is found")
          (is (str/starts-with? (:url r) "http://localhost:")
              "the caller's URL, unchanged (sl-bfmd); the family that listens is :address"))))))

(deftest a-reserved-v4-address-takes-no-dial-and-cannot-be-listened-on
  ;; sl-9zam: the reservation the ipv6-only case relies on
  (let [port (unlistened-port)
        hold (reserve-v4 port)]
    (is (some? hold) "a free 127.0.0.1 port can be reserved")
    (try
      (is (thrown? java.io.IOException
                   (with-open [c (java.net.Socket.)]
                     (.connect c (java.net.InetSocketAddress. "127.0.0.1" (int port)) 500)))
          "a dial to the reserved address never connects (refused, or timed out on macOS)")
      (is (thrown? java.io.IOException
                   (with-open [_ (java.net.ServerSocket. port 1 (java.net.InetAddress/getByName "127.0.0.1"))]))
          "no stranger can listen there while it is held")
      (finally (.close ^java.net.Socket hold)))))

(deftest v6-literals-are-compressed
  (let [lit #(ready/literal (java.net.InetAddress/getByName %))]
    (is (= "[::1]" (lit "::1")))
    (is (= "[::]" (lit "::")))
    (is (= "[fe80::1]" (lit "fe80::1")))
    (is (= "[2001:db8::8:800:200c:417a]" (lit "2001:db8:0:0:8:800:200c:417a")))
    (is (= "[2001:db8::1:0:0:1]" (lit "2001:db8:0:0:1:0:0:1"))
        "the longest zero run collapses; on a tie, the leftmost")
    (is (= "[1:2:3:4:5:6:7:8]" (lit "1:2:3:4:5:6:7:8")) "nothing to collapse")
    (is (= "[1:0:2:3:4:5:6:7]" (lit "1:0:2:3:4:5:6:7")) "a lone zero group is not collapsed")))

(deftest nothing-listening-names-every-address
  (let [port (unlistened-port)
        ex (try (ready/wait-for {:host "localhost" :port port}
                                {:deadline-ms 400 :interval-ms 50 :connect-timeout-ms 300})
                nil
                (catch clojure.lang.ExceptionInfo e e))]
    (is (some? ex) "throws at the deadline")
    (let [{:keys [type host addresses refusals deadline-ms]} (ex-data ex)]
      (is (= :setup/not-ready type))
      (is (= "localhost" host))
      (is (= 400 deadline-ms))
      (is (= (count (ready/addresses "localhost")) (count addresses)) "every resolved address was tried")
      (is (every? string? (vals refusals)) "each with the refusal it gave")
      (is (str/includes? (ex-message ex) (str "localhost:" port)))
      (doseq [lit addresses]
        (is (str/includes? (ex-message ex) (str lit ":" port))
            (str "the message names " lit))))))

(deftest unresolvable-host-is-a-clean-not-ready
  (let [ex (try (ready/wait-for {:host "no-such-host.invalid" :port 80}
                                {:deadline-ms 100 :interval-ms 50})
                nil
                (catch clojure.lang.ExceptionInfo e e))]
    (is (some? ex))
    (is (= [] (:addresses (ex-data ex))))
    (is (str/includes? (ex-message ex) "does not resolve"))))

(deftest probe-reports-per-address
  (let [port (unlistened-port)
        {:keys [addresses]} (ready/probe {:host "127.0.0.1" :port port} {:connect-timeout-ms 300})]
    (is (= 1 (count addresses)) "a literal resolves to itself")
    (is (false? (:answers? (first addresses))))
    (is (string? (:refusal (first addresses))))))

;; -----------------------------------------------------------------------------
;; sl-p6bd (Warden 0.5.8): the deadline is the total wait. A fake clock
;; drives wait-for through its now-ms / sleep! seams; dial is stubbed.
;; -----------------------------------------------------------------------------

(defn- fake-world
  "A fake clock starting at 0 and a recording dial. `answers` is a fn
   [literal t-ms] → refusal string or nil (answered); each dial costs
   `dial-cost` ms on the clock (or its timeout, whichever is smaller)."
  [answers dial-cost]
  (let [clock (atom 0) dials (atom []) sleeps (atom [])]
    {:clock clock :dials dials :sleeps sleeps
     :redefs {#'ready/now-ms (fn [] @clock)
              #'ready/sleep! (fn [ms] (swap! sleeps conj ms) (swap! clock + ms))
              #'ready/dial (fn [a _port timeout-ms]
                             (let [lit (ready/literal a)
                                   at @clock]
                               (swap! dials conj [lit timeout-ms at])
                               (swap! clock + (min dial-cost timeout-ms))
                               (answers lit at)))}}))

(defn- two-addresses [_host]
  [(java.net.InetAddress/getByName "127.0.0.1") (java.net.InetAddress/getByName "::1")])

(deftest an-interval-larger-than-the-budget-sleeps-only-the-time-left
  (let [{:keys [redefs dials sleeps clock]} (fake-world (constantly "refused") 5)]
    (with-redefs-fn (assoc redefs #'ready/addresses (fn [_] [(java.net.InetAddress/getByName "127.0.0.1")]))
      #(is (thrown-with-msg? clojure.lang.ExceptionInfo #"after 50 ms"
                             (ready/wait-for {:host "localhost" :port 9} {:deadline-ms 50 :interval-ms 5000}))))
    (is (every? #(<= % 50) @sleeps) (str "no sleep longer than the time left: " @sleeps))
    (is (<= @clock 50) (str "the whole wait stayed inside the deadline: " @clock " ms"))
    (is (= 1 (count @dials)) "the one pass, then the deadline")))

(deftest the-first-dial-can-use-the-budget-and-later-dials-are-capped-or-skipped
  (let [{:keys [redefs dials]} (fake-world (constantly "refused") 1000)]
    (with-redefs-fn (assoc redefs #'ready/addresses two-addresses)
      #(is (thrown? clojure.lang.ExceptionInfo
                    (ready/wait-for {:host "localhost" :port 9} {:deadline-ms 300 :interval-ms 50 :connect-timeout-ms 1000}))))
    (let [[[_ t1 _] [_ t2 _]] @dials]
      (is (= 300 t1) "the first dial's timeout is capped at the time left")
      (is (= 1 t2) "the first pass still dials every address — at the 1 ms floor once the time is gone")
      (is (= 2 (count @dials)) "no second pass after the deadline"))))

(deftest a-zero-deadline-still-dials-once-and-a-success-there-counts
  ;; Tower's pin on sl-p6bd.
  (let [{:keys [redefs dials]} (fake-world (fn [lit _] (when-not (= lit "127.0.0.1") "refused")) 0)]
    (with-redefs-fn (assoc redefs #'ready/addresses two-addresses)
      #(is (= "127.0.0.1" (:address (ready/wait-for {:host "localhost" :port 9} {:deadline-ms 0})))))
    (is (= 1 (count @dials)))))

(deftest a-success-after-the-deadline-is-not-taken
  ;; The server comes up at t=400; the deadline is 300. Before, a full
  ;; interval's sleep past the deadline let one more pass find it.
  (let [{:keys [redefs dials]} (fake-world (fn [_ at] (when (< at 400) "refused")) 0)]
    (with-redefs-fn (assoc redefs #'ready/addresses (fn [_] [(java.net.InetAddress/getByName "127.0.0.1")]))
      #(is (thrown? clojure.lang.ExceptionInfo
                    (ready/wait-for {:host "localhost" :port 9} {:deadline-ms 300 :interval-ms 250}))))
    (is (every? (fn [[_ _ at]] (< at 300)) @dials) (str "every dial began inside the deadline: " @dials))))

(deftest a-real-closed-port-with-a-long-interval-ends-near-its-deadline
  ;; Opus's probe: a 50 ms deadline and a 3 s interval took 3009 ms. The
  ;; ceiling is generous so a loaded machine cannot flake it (Tower).
  (let [port (unlistened-port)
        t0 (System/nanoTime)]
    (is (thrown? clojure.lang.ExceptionInfo
                 (ready/wait-for {:host "127.0.0.1" :port port} {:deadline-ms 50 :interval-ms 3000})))
    (is (< (/ (- (System/nanoTime) t0) 1e6) 1500) "well under the 3 s interval")))

(deftest loopback-hosts-are-told-without-a-lookup
  ;; sl-bfmd (c): what sl doctor dials
  (doseq [h ["localhost" "LOCALHOST" "app.localhost" "127.0.0.1" "127.1.2.3" "::1" "[::1]"
             "0:0:0:0:0:0:0:1"]]
    (is (ready/loopback-host? h) h))
  (doseq [h ["example.com" "10.0.0.1" "128.0.0.1" "localhost.example.com" "::2" "app_web"]]
    (is (not (ready/loopback-host? h)) h)))
