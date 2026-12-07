(ns shiftlefter.demo.fixture.playground.locators
  "LOCATOR KINDS page (sl-73wa § 1): the same two controls — a submit button
   and a labelled email input — reachable by every strategy in
   docs/LOCATORS.md's rankings, with the doc's \"what survives what\" table
   made executable by a `?change=` dial.

   Served at /playground/locators[?change=none|reskin|copy|i18n|restructure|rename].
   Every variant renders the SAME controls after ONE kind of change:

   - reskin      — every class renamed to a hashed one (CSS redesign / framework regeneration)
   - copy        — the visible copy edited (Place order → Submit order; Email address → Your email)
   - i18n        — lang=de, copy and accessible names translated
   - restructure — controls reparented and reordered (extra wrappers, label after input, actions first)
   - rename      — ids and classes regenerated; the test attribute carried with the control
                   (the doc's discipline: the attribute moves with the semantic control)

   Each case declares the set of changes its binding SURVIVES (`:survives`),
   transcribed from the doc's table; the gated self-check resolves every case
   under every change and asserts the measured outcome equals the declared
   one — the table, measured on a real browser instead of asserted in prose.

   What the shipped binding vocabulary cannot say as itself (role +
   accessible name, <label for>, visible text) is PLANNED (ref sl-l8d) and
   carries the XPath workaround an author would write today; the matrix says
   what that workaround costs (it breaks on copy and locale, where a real
   role/label locator would merely signal)."
  (:require [clojure.string :as str]
            [shiftlefter.demo.fixture.playground.common :as c]))

;; -----------------------------------------------------------------------------
;; Cases
;; -----------------------------------------------------------------------------

(def all-changes (set c/changes))

(defn- mk-case [slug element strategy support ref binding survives note]
  {:case (str "locators." element "." slug) :page :locators :element (str "locators." element)
   :strategy strategy :support support :ref ref :binding binding
   :survives (conj (set survives) :none) :note note})

(def cases
  (c/check-cases!
   [;; --- the submit button -------------------------------------------------
    (mk-case "testid" "submit" :testid :supported nil
           {:testid "checkout.submitOrder"}
           all-changes
           "Dedicated automation attribute, named by product intent; survives every change by construction.")
    (mk-case "role-name" "submit" :role-name :planned "sl-l8d"
           {:xpath "//*[(self::button or @role='button') and normalize-space(.)='Place order']"}
           #{:reskin :restructure :rename}
           "No role+name binding kind ships; this XPath approximates it with the visible text, so it BREAKS on copy/i18n where a real role+name locator would signal.")
    (mk-case "text" "submit" :text :planned "sl-l8d"
           {:xpath "//*[normalize-space(text())='Place order']"}
           #{:reskin :restructure :rename}
           "Visible text as the handle; no :text binding kind ships, XPath text() is the workaround. Breaks on copy edit and locale switch.")
    (mk-case "id" "submit" :id :supported nil
           {:id "submit-order"}
           #{:reskin :copy :i18n :restructure}
           "Stable human-authored id; breaks only when ids are regenerated.")
    (mk-case "css-attr" "submit" :css-attr :supported nil
           {:css "button[type='submit']"}
           all-changes
           "Semantic attribute selector; survives every change here because the control stays a submit button.")
    (mk-case "css-class" "submit" :css-class :supported nil
           {:css ".btn.btn-primary"}
           #{:copy :i18n :restructure}
           "Layout classes as identity; breaks on reskin and on a refactor that renames classes.")
    (mk-case "structural" "submit" :structural :supported nil
           {:css "form > div:nth-child(2) > button"}
           #{:reskin :copy :i18n :rename}
           "Positional structure; breaks the moment the form is reparented or reordered.")
    (mk-case "xpath" "submit" :xpath :supported nil
           {:xpath "//form/div[2]/button"}
           #{:reskin :copy :i18n :rename}
           "Positional XPath (not text-based): survives copy and locale, breaks on restructure.")
    ;; --- the email input ---------------------------------------------------
    (mk-case "testid" "email" :testid :supported nil
           {:testid "checkout.email"}
           all-changes
           "Dedicated automation attribute on a form field.")
    (mk-case "label" "email" :label :planned "sl-l8d"
           {:xpath "//input[@id=//label[normalize-space(.)='Email address']/@for]"}
           #{:reskin :restructure :rename}
           "No label binding kind ships; XPath follows <label for> by the label's text, so it breaks on copy/i18n though it survives reparenting and id renames (the for/id pair moves together).")
    (mk-case "id" "email" :id :supported nil
           {:id "email-address"}
           #{:reskin :copy :i18n :restructure}
           "Stable id on the field.")
    (mk-case "css-attr" "email" :css-attr :supported nil
           {:css "input[name='email']"}
           all-changes
           "The form field's name attribute: a semantic contract the backend also depends on.")
    (mk-case "css-class" "email" :css-class :supported nil
           {:css ".input-email"}
           #{:copy :i18n :restructure}
           "Styling class as identity.")
    (mk-case "structural" "email" :structural :supported nil
           {:css "form > div:nth-child(1) > input"}
           #{:reskin :copy :i18n :rename}
           "Positional structure around the field.")
    (mk-case "xpath" "email" :xpath :supported nil
           {:xpath "//label[normalize-space(.)='Email address']/following-sibling::input[1]"}
           #{:reskin :rename}
           "Text-anchored sibling axis: breaks on copy, locale AND restructure — the doc's asterisk on the XPath column.")]))

;; -----------------------------------------------------------------------------
;; Markup under each change
;; -----------------------------------------------------------------------------

(def ^:private strings
  {:none        {:lang "en" :submit "Place order"      :label "Email address"}
   :reskin      {:lang "en" :submit "Place order"      :label "Email address"}
   :copy        {:lang "en" :submit "Submit order"     :label "Your email"}
   :i18n        {:lang "de" :submit "Bestellung aufgeben" :label "E-Mail-Adresse"}
   :restructure {:lang "en" :submit "Place order"      :label "Email address"}
   :rename      {:lang "en" :submit "Place order"      :label "Email address"}})

(def ^:private classes
  {:form "order-form" :field "field" :label "field-label" :input "input input-email"
   :actions "actions" :button "btn btn-primary" :wrap "btn-wrap" :control "control"})

(def ^:private hashed-classes
  {:form "css-1a2b3c" :field "css-4d5e6f" :label "css-7g8h9i" :input "css-j1k2l3"
   :actions "css-m4n5o6" :button "css-p7q8r9" :wrap "css-s1t2u3" :control "css-v4w5x6"})

(def ^:private ids {:input "email-address" :button "submit-order"})
(def ^:private renamed-ids {:input "f-9c1e" :button "b-3a7d"})

(defn- controls
  "The two controls under `change`. The data-testid stays with the control
   under every change; the role/name expectations follow the copy."
  [change]
  (let [s (strings change)
        k (if (#{:reskin :rename} change) hashed-classes classes)
        i (if (= change :rename) renamed-ids ids)
        label (c/el "label" {:for (:input i) :class (:label k)} (:label s))
        input (c/el "input" (merge {:id (:input i) :name "email" :type "email" :class (:input k)
                                    :data-testid "checkout.email"}
                                   (c/tagged "locators.email" "textbox" (:label s)))
                    nil)
        button (c/el "button" (merge {:id (:button i) :type "submit" :class (:button k)
                                      :data-testid "checkout.submitOrder"}
                                     (c/tagged "locators.submit" "button" (:submit s)))
                     (:submit s))]
    (if (= change :restructure)
      ;; actions first; the button wrapped; the input wrapped and labelled after
      (c/el "form" {:id "order-form" :class (:form k)}
            (c/el "div" {:class (:actions k)} (c/el "span" {:class (:wrap k)} button))
            (c/el "div" {:class (:field k)}
                  (c/el "div" {:class (:control k)} input) label))
      (c/el "form" {:id "order-form" :class (:form k)}
            (c/el "div" {:class (:field k)} label input)
            (c/el "div" {:class (:actions k)} button)))))

(defn parse-change
  "The `?change=` value of a query string → keyword, :none when absent, nil
   when unknown (the handler answers 400 — a fixture must be loud)."
  [query-string]
  (let [v (some->> (str/split (or query-string "") #"&")
                   (keep #(let [[k v] (str/split % #"=" 2)] (when (= k "change") v)))
                   first)]
    (cond (nil? v) :none
          (contains? all-changes (keyword v)) (keyword v)
          :else nil)))

(defn html
  "The page under `change` (a keyword from `common/changes`)."
  [change]
  (c/page-shell
   {:title (str "Locator kinds — change: " (name change))
    :lang (:lang (strings change))
    :cases cases
    :body (str "<p>Two controls, every strategy. This render applies the change <strong>" (name change) "</strong>; the others: "
               (str/join " · " (for [ch c/changes] (str "<a href=\"/playground/locators?change=" (name ch) "\">" (name ch) "</a>")))
               ".</p>\n"
               "<section class=\"sl-controls\" data-sl-change=\"" (name change) "\">" (controls change) "</section>")}))
