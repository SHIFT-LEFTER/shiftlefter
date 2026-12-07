(ns shiftlefter.webdriver.etaoin.frame-reset-test
  "sl-scrc: after a navigation the PAGE caused from inside a frame,
   ChromeDriver keeps its context on the dead frame and Find Elements
   answers [] until a command runs in the frame's script context (measured
   live, ChromeDriver 158; the measures are on the bead). The WebDriver
   record tracks \"inside a frame\" and, only on an EMPTY document-scope
   find inside one, asks `window === window.top` — the script is what makes
   the driver reset, and its answer says whether it did. The driver here is
   etaoin's API redefined; the live pair is windows_frames_e2e_test."
  (:require [clojure.test :refer [deftest is testing]]
            [etaoin.api :as eta]
            [shiftlefter.browser.protocol :as bp]
            [shiftlefter.webdriver.etaoin.browser :as eb]
            [shiftlefter.webdriver.etaoin.session :as session]))

(defn- browser [] (eb/make-etaoin-browser {:session "s"}))

(defn- driver
  "A fake driver: `answers` is a vector of Find Elements answers handed out
   in order (the last repeats); `top?` the check script's answer (or a fn
   that throws). Returns {:calls atom} and installs the redefs around `f`."
  [{:keys [answers top?]} f]
  (let [calls (atom [])
        finds (atom answers)]
    (with-redefs [eta/query-all (fn [_ q]
                                  (swap! calls conj [:find q])
                                  (let [[a & more] @finds]
                                    (when (seq more) (reset! finds more))
                                    a))
                  eta/js-execute (fn [_ script & _]
                                   (swap! calls conj [:script script])
                                   (if (fn? top?) (top?) top?))
                  eta/displayed-el? (fn [_ _] true)
                  eta/get-element-text-el (fn [_ el] (str "text of " el))
                  eta/el->ref (fn [el] {:ref el})
                  eta/switch-frame* (fn [_ _] (swap! calls conj [:switch-frame]))
                  eta/switch-frame-top (fn [_] (swap! calls conj [:switch-top]))
                  eta/switch-window (fn [_ _] (swap! calls conj [:switch-window]))
                  eta/go (fn [_ _] (swap! calls conj [:go]))]
      (f calls))))

(defn- scripts [calls] (count (filter #(= :script (first %)) @calls)))
(defn- finds [calls] (count (filter #(= :find (first %)) @calls)))
(defn- framed? [b] @(:frame b))

(defn- enter-frame! [b]
  ;; the frame element is found (one find), then the driver switches
  (bp/switch-to-frame! b {:q {:id "payment"}}))

(deftest outside-a-frame-an-empty-find-costs-nothing-more
  (driver {:answers [[]] :top? true}
          (fn [calls]
            (let [b (browser)]
              (is (= 0 (bp/element-count b {:q {:css "#x"}})))
              (is (false? (bp/visible? b {:q {:css "#x"}})))
              (is (thrown? Exception (bp/get-text b {:q {:css "#x"}})) "absence is still no such element")
              (is (= 0 (scripts calls)) "no check outside a frame")))))

(deftest inside-a-dead-frame-the-check-resets-and-the-find-runs-once-more
  (doseq [[label op expect] [["element-count" #(bp/element-count % {:q {:css "#confirmation"}}) 1]
                             ["query-all (document scope)" #(bp/query-all % nil {:q {:css "#confirmation"}}) [{:el "c1"}]]
                             ["a single-element op (->el-id)" #(bp/get-text % {:q {:css "#confirmation"}}) "text of c1"]]]
    (testing label
      (driver {:answers [["frame-el"] [] ["c1"]] :top? true}
              (fn [calls]
                (let [b (browser)]
                  (enter-frame! b)
                  (is (framed? b))
                  (reset! calls [])
                  (is (= expect (op b)))
                  (is (= 1 (scripts calls)) "one check")
                  (is (= 2 (finds calls)) "the empty find, then the find after the reset")
                  (is (= "return window === window.top;" (second (first (filter #(= :script (first %)) @calls)))))
                  (is (not (framed? b)) "the flag is cleared: the driver is at the top")
                  (testing "a later empty find makes no check"
                    (reset! calls [])
                    (with-redefs [eta/query-all (fn [_ q] (swap! calls conj [:find q]) [])]
                      (is (= 0 (bp/element-count b {:q {:css "#gone"}}))))
                    (is (= 0 (scripts calls))))))))))

(deftest inside-a-live-frame-an-empty-answer-stands-after-one-check
  ;; C3: the price of detection, accepted — one script per empty look
  (driver {:answers [["frame-el"] []] :top? false}
          (fn [calls]
            (let [b (browser)]
              (enter-frame! b)
              (reset! calls [])
              (is (= 0 (bp/element-count b {:q {:css "#nothing"}})))
              (is (= 1 (scripts calls)))
              (is (= 1 (finds calls)) "no second find: the frame is live")
              (is (framed? b) "still inside the frame")
              (reset! calls [])
              (is (false? (bp/visible? b {:q {:css "#nothing"}})) "should not see reads absent, as before")
              (is (= 1 (scripts calls)) "one script per empty look inside a live frame")))))

(deftest inside-a-frame-a-found-element-costs-nothing-more
  (driver {:answers [["frame-el"] ["card"]] :top? true}
          (fn [calls]
            (let [b (browser)]
              (enter-frame! b)
              (reset! calls [])
              (is (= "text of card" (bp/get-text b {:q {:css "#card"}})))
              (is (= 0 (scripts calls)))
              (is (framed? b))))))

(deftest the-flag-follows-every-switch-and-navigation
  (driver {:answers [["frame-el"]] :top? true}
          (fn [_]
            (let [b (browser)]
              (is (not (framed? b)) "a launched browser starts at the top")
              (enter-frame! b)
              (is (framed? b))
              (enter-frame! b)
              (is (framed? b) "a switch made inside a frame goes deeper: still inside")
              (bp/switch-to-main-frame! b)
              (is (not (framed? b)) "main frame")
              (enter-frame! b)
              (bp/switch-to-window! b "w2")
              (is (not (framed? b)) "a window switch resets the driver to the top")
              (enter-frame! b)
              (bp/open-to! b "http://x/next")
              (is (not (framed? b)) "Navigate To resets the driver to the top")))))

(deftest a-check-that-throws-is-the-drivers-answer
  ;; J3: e.g. no such frame — never swallowed into absence
  (let [no-frame (ex-info "no such frame" {:type :etaoin/http-error :response {:value {:error "no such frame"}}})]
    (driver {:answers [["frame-el"] []] :top? #(throw no-frame)}
            (fn [_]
              (let [b (browser)]
                (enter-frame! b)
                (let [e (try (bp/element-count b {:q {:css "#x"}}) nil (catch Exception e e))]
                  (is (some? e))
                  (is (re-find #"no such frame" (str (ex-message e) (pr-str (ex-data e))))))
                (let [e (try (bp/visible? b {:q {:css "#x"}}) :no-throw (catch Exception e e))]
                  (is (not= false e) "visible? does not read it as not visible")))))))

(deftest an-attached-session-starts-not-knowing-its-frame
  ;; Tower's C1: connect-to-existing! (a costume's attach, every reconnect)
  ;; builds with :frame-unknown?; the first empty find checks once.
  (driver {:answers [[]] :top? true}
          (fn [calls]
            (let [b (eb/make-etaoin-browser {:session "s"} {:frame-unknown? true})]
              (is (framed? b))
              (is (= 0 (bp/element-count b {:q {:css "#x"}})))
              (is (= 1 (scripts calls)) "one check, at the top it answers true")
              (is (not (framed? b)) "and clears the flag")
              (reset! calls [])
              (bp/element-count b {:q {:css "#x"}})
              (is (= 0 (scripts calls)) "never again"))))
  (testing "the attach path builds it so; a launch starts at the top"
    (with-redefs [eta/chrome (fn [_] {:session "attached"})]
      (let [r (session/connect-to-existing! {:port 9})]
        (is (some? (:browser r)) (pr-str r))
        (is (true? @(:frame (:browser r))) "connect-to-existing!: frame unknown")))
    (is (false? @(:frame (eb/make-etaoin-browser {:session "launched"}))) "a new session: at the top")))
