(ns shiftlefter.webdriver.etaoin.window-order-test
  "sl-zpau (Tower's F1): the WebDriver adapter reconstructs creation order
   from a driver that reports the first window, then the others newest
   first — so `switches to the next window` lands on the same window on
   both backends, with three windows and with a burst."
  (:require [clojure.test :refer [deftest is testing]]
            [shiftlefter.webdriver.etaoin.browser :as eta-browser]))

(def ^:private order eta-browser/remembered-window-order)

(deftest first-read-seeds-with-the-current-window-then-the-rest-oldest-first
  (testing "ChromeDriver's [first, newest, …] becomes creation order"
    (is (= ["w0" "w1" "w2"] (order [] ["w0" "w2" "w1"] "w0"))))
  (testing "one window"
    (is (= ["w0"] (order [] ["w0"] "w0"))))
  (testing "no current (closed before the first read): the driver's order reversed"
    (is (= ["w1" "w2"] (order [] ["w2" "w1"] nil)))))

(deftest later-reads-append-new-handles-in-reverse-of-the-driver-order
  (testing "one window opened between reads"
    (is (= ["w0" "w1"] (order ["w0"] ["w0" "w1"] "w0"))))
  (testing "a burst of two between reads: newest first from the driver → creation order"
    (is (= ["w0" "w1" "w2" "w3"] (order ["w0" "w1"] ["w0" "w3" "w2" "w1"] "w0"))))
  (testing "the remembered order is stable whatever the driver's order of old handles"
    (is (= ["w0" "w1" "w2"] (order ["w0" "w1" "w2"] ["w2" "w0" "w1"] "w1")))))

(deftest closed-windows-are-dropped-and-the-rest-keep-their-place
  (is (= ["w0" "w2"] (order ["w0" "w1" "w2"] ["w0" "w2"] "w0")))
  (testing "a closed current window: dropped, order kept, nothing current"
    (is (= ["w0" "w2"] (order ["w0" "w1" "w2"] ["w2" "w0"] nil)))))
