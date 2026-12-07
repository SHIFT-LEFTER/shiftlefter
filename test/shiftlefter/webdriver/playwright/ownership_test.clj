(ns shiftlefter.webdriver.playwright.ownership-test
  "Whoever creates a browser owns it until it is handed over (sl-1lmg b),
   and the costume attach announces the first-run download as a launch
   does (sl-pg34). No browser and no Playwright driver start:
   `Playwright.create()` is the `create-playwright` seam, stubbed with a
   recorded Closeable, and `ensure-browsers!` is stubbed."
  (:require [clojure.test :refer [deftest is testing]]
            [shiftlefter.webdriver.playwright.browser :as pwb]))

(defn- recorded-pw
  "A stand-in for a Playwright instance: closing it is recorded, and every
   other call on it throws (no such method), as a launch failing after
   create() would."
  [events]
  (reify java.lang.AutoCloseable
    (close [_] (swap! events conj :closed))))

(deftest a-launch-that-throws-after-create-closes-what-it-made
  (doseq [members [:current :found]]
    (testing (str "members " members)
      (let [events (atom [])]
        (with-redefs [pwb/ensure-browsers! (fn [] (swap! events conj :ensured))
                      pwb/create-playwright (fn [] (swap! events conj :created) (recorded-pw events))]
          (is (thrown? Exception (pwb/launch-playwright-browser {:members members})))
          (is (= [:ensured :created :closed] @events)
              "the driver created is closed once, before the throw leaves"))))))

(deftest the-attach-announces-the-download-before-create
  ;; sl-xh38: one connect for both attaches, a costume's Chrome and an
  ;; interface's :cdp-endpoint.
  (let [events (atom [])]
    (with-redefs [pwb/ensure-browsers! (fn [] (swap! events conj :ensured))
                  pwb/create-playwright (fn [] (swap! events conj :created) (recorded-pw events))]
      (is (thrown? Exception (pwb/connect-playwright-over-cdp {:endpoint "http://127.0.0.1:1"})))
      (is (= [:ensured :created :closed] @events)
          "ensure-browsers! first (the notice), as a launch does; the attach's own clean-up still closes"))))
