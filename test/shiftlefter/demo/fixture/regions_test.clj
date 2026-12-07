(ns shiftlefter.demo.fixture.regions-test
  "The :regions page family (sl-5va3): four pages, served; the item page's
   heading carries the id the router bound."
  (:require [clojure.string :as str]
            [clojure.test :refer [deftest is testing]]
            [shiftlefter.demo.fixture.server :as server]
            ;; Side-effect: registers the :regions page.
            [shiftlefter.demo.fixture.regions]))

(defn- status-of [url]
  (let [conn (doto (.openConnection (java.net.URL. url))
               (.setRequestProperty "Connection" "close"))]
    (.getResponseCode conn)))

(deftest regions-pages-serve
  (server/with-fixture-server
    {:pages [:regions]}
    (fn [{:keys [base-url]}]
      (testing "the list links every item, in order"
        (let [body (slurp (str base-url "/playground/items"))]
          (is (str/includes? body "data-testid=\"items\""))
          (is (= 10 (count (re-seq #"data-testid=\"item\"" body))))
          (is (str/includes? body "href=\"/playground/items/7\">Item 7<"))))
      (testing "an item page's heading carries the id off the URL"
        (let [body (slurp (str base-url "/playground/items/7"))]
          (is (str/includes? body "<h1 data-testid=\"heading\">Item 7</h1>")))
        (is (str/includes? (slurp (str base-url "/playground/items/42"))
                           "<h1 data-testid=\"heading\">Item 42</h1>")
            "any id serves — the page family is open, the list is just ten of them"))
      (testing "the docs index and its nested child"
        (is (str/includes? (slurp (str base-url "/playground/docs"))
                           "<h1 data-testid=\"heading\">Docs</h1>"))
        (is (str/includes? (slurp (str base-url "/playground/docs/guide/intro"))
                           "<h1 data-testid=\"heading\">Intro</h1>")))
      (testing "the id is one segment: deeper paths and the bare family root are 404"
        (is (= 404 (status-of (str base-url "/playground/items/7/edit"))))
        (is (= 404 (status-of (str base-url "/playground/docs/guide"))))))))
