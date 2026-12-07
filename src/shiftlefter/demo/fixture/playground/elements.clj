(ns shiftlefter.demo.fixture.playground.elements
  "ELEMENT KINDS page (sl-73wa § 2): one of every control kind, each tagged
   with its EXPECTED computed accessibility identity (`data-sl-role`,
   `data-sl-name`) — sl-37b2's permanent kinds table, grown from the sl-81p9
   spike's throwaway /a11y route (button, input+label, link, div role=,
   aria-label, none).

   Served at /playground/elements. Every case binds by test attribute; the
   strategy under test here is not the locator but the IDENTITY: the gated
   self-check reads the computed role and accessible name through the
   WebDriver endpoints and asserts them against the declared pair. Expected
   values were measured on Chrome 154 through ChromeDriver and are the
   HTML-AAM mapping as Chrome computes it; an element with no identity
   declares none (the absence case reads role \"generic\" / name \"\")."
  (:require [shiftlefter.demo.fixture.playground.common :as c]))

(defn- labelled
  "A <label for> + control pair."
  [id text control]
  (str (c/el "label" {:for id} text) control))

(defn- input [id type slug role name & [extra]]
  (c/el "input" (merge {:id id :type type :data-testid (str "el." slug)} (c/tagged (str "elements." slug) role name) extra) nil))

(def ^:private kinds
  "[slug role name markup note] — role/name nil = no identity expected."
  [["button" "button" "Save changes"
    (c/el "button" (merge {:type "button" :data-testid "el.button"} (c/tagged "elements.button" "button" "Save changes")) "Save changes")
    "A native button; name from content."]
   ["button-disabled" "button" "Locked"
    (c/el "button" (merge {:type "button" :disabled true :data-testid "el.button-disabled"} (c/tagged "elements.button-disabled" "button" "Locked")) "Locked")
    "A disabled native button (sl-agwn): present, enabled? false — distinct from absent."]
   ["link" "link" "Back to index"
    (c/el "a" (merge {:href "/playground" :data-testid "el.link"} (c/tagged "elements.link" "link" "Back to index")) "Back to index")
    "An anchor with href; name from content."]
   ["input-text" "textbox" "Full name" (labelled "in-text" "Full name" (input "in-text" "text" "input-text" "textbox" "Full name")) "Text input named by <label for>."]
   ["input-email" "textbox" "Email" (labelled "in-email" "Email" (input "in-email" "email" "input-email" "textbox" "Email")) "type=email computes as textbox."]
   ["input-password" "textbox" "Password" (labelled "in-password" "Password" (input "in-password" "password" "input-password" "textbox" "Password")) "type=password computes as textbox."]
   ["input-search" "searchbox" "Find" (labelled "in-search" "Find" (input "in-search" "search" "input-search" "searchbox" "Find")) "type=search is a searchbox."]
   ["input-tel" "textbox" "Phone" (labelled "in-tel" "Phone" (input "in-tel" "tel" "input-tel" "textbox" "Phone")) "type=tel computes as textbox."]
   ["input-url" "textbox" "Website" (labelled "in-url" "Website" (input "in-url" "url" "input-url" "textbox" "Website")) "type=url computes as textbox."]
   ["input-number" "spinbutton" "Quantity" (labelled "in-number" "Quantity" (input "in-number" "number" "input-number" "spinbutton" "Quantity")) "type=number is a spinbutton."]
   ["input-range" "slider" "Volume" (labelled "in-range" "Volume" (input "in-range" "range" "input-range" "slider" "Volume")) "type=range is a slider."]
   ["input-date" "Date" "Start date" (labelled "in-date" "Start date" (input "in-date" "date" "input-date" "Date" "Start date")) "type=date: ChromeDriver reports Chrome's internal role name \"Date\", not an ARIA role (measured, Chrome 154)."]
   ["input-time" "InputTime" "Start time" (labelled "in-time" "Start time" (input "in-time" "time" "input-time" "InputTime" "Start time")) "type=time: internal role name \"InputTime\" (measured, Chrome 154)."]
   ["input-color" "ColorWell" "Accent color" (labelled "in-color" "Accent color" (input "in-color" "color" "input-color" "ColorWell" "Accent color")) "type=color: internal role name \"ColorWell\" (measured, Chrome 154)."]
   ["input-file" "button" "Attachment" (labelled "in-file" "Attachment" (input "in-file" "file" "input-file" "button" "Attachment")) "type=file: Chrome's computed role (measured)."]
   ["input-hidden" nil nil (input "in-hidden" "hidden" "input-hidden" nil nil {:value "token"}) "type=hidden is not in the accessibility tree: no identity."]
   ["input-checkbox" "checkbox" "Subscribe" (str (input "in-check" "checkbox" "input-checkbox" "checkbox" "Subscribe") (c/el "label" {:for "in-check"} "Subscribe")) "Checkbox with a trailing label."]
   ["input-radio-small" "radio" "Small"
    (c/el "fieldset" {} (c/el "legend" {} "Size")
          (input "in-radio-s" "radio" "input-radio-small" "radio" "Small" {:name "size" :value "s"}) (c/el "label" {:for "in-radio-s"} "Small")
          (input "in-radio-l" "radio" "input-radio-large" "radio" "Large" {:name "size" :value "l"}) (c/el "label" {:for "in-radio-l"} "Large"))
    "Radio in a fieldset/legend group."]
   ["input-radio-large" "radio" "Large" nil "The second radio of the group above (rendered there)."]
   ["input-submit" "button" "Send" (input "in-submit" "submit" "input-submit" "button" "Send" {:value "Send"}) "input type=submit: name from value."]
   ["input-reset" "button" "Reset" (input "in-reset" "reset" "input-reset" "button" "Reset" {:value "Reset"}) "input type=reset."]
   ["input-button" "button" "Preview" (input "in-button" "button" "input-button" "button" "Preview" {:value "Preview"}) "input type=button."]
   ["input-aria-label" "textbox" "Search products"
    (input "in-aria" "text" "input-aria-label" "textbox" "Search products" {:aria-label "Search products"})
    "Name from aria-label, no visible label (the 81p9 aria-label case)."]
   ["select" "combobox" "Country"
    (labelled "sel-one" "Country" (c/el "select" (merge {:id "sel-one" :data-testid "el.select"} (c/tagged "elements.select" "combobox" "Country"))
                                        (c/el "option" {} "Sweden") (c/el "option" {} "Norway")))
    "Single select computes as combobox."]
   ["select-multiple" "listbox" "Toppings"
    (labelled "sel-many" "Toppings" (c/el "select" (merge {:id "sel-many" :multiple true :data-testid "el.select-multiple"} (c/tagged "elements.select-multiple" "listbox" "Toppings"))
                                          (c/el "option" {} "Olives") (c/el "option" {} "Capers")))
    "select multiple computes as listbox."]
   ["textarea" "textbox" "Comments"
    (labelled "ta" "Comments" (c/el "textarea" (merge {:id "ta" :data-testid "el.textarea"} (c/tagged "elements.textarea" "textbox" "Comments")) ""))
    "Textarea is a textbox."]
   ["contenteditable-raw" "generic" ""
    (c/el "div" (merge {:contenteditable "true" :data-testid "el.contenteditable-raw"} (c/tagged "elements.contenteditable-raw" "generic" "")) "Edit me")
    "A bare contenteditable div has NO textbox identity — the identity gap this page exists to show."]
   ["contenteditable-textbox" "textbox" "Notes"
    (c/el "div" (merge {:contenteditable "true" :role "textbox" :aria-label "Notes" :data-testid "el.contenteditable-textbox"} (c/tagged "elements.contenteditable-textbox" "textbox" "Notes")) "Edit me")
    "The same div given role=textbox and a name."]
   ["div-role-tab" "tab" "Settings"
    (c/el "div" (merge {:role "tab" :data-testid "el.div-role-tab"} (c/tagged "elements.div-role-tab" "tab" "Settings")) "Settings")
    "A div with an explicit ARIA role (the 81p9 div-role case)."]
   ["plain-div" "generic" ""
    (c/el "div" (merge {:data-testid "el.plain-div"} (c/tagged "elements.plain-div" "generic" "")) "plain text, no role, no name")
    "The absence case: role generic, empty name (never an error — sl-81p9)."]
   ["table" "table" "Orders"
    (c/el "table" (merge {:data-testid "el.table"} (c/tagged "elements.table" "table" "Orders"))
          (c/el "caption" {} "Orders")
          (c/el "thead" {} (c/el "tr" (c/tagged "elements.table-header-row" "row" "Id Total")
                                 (c/el "th" (merge {:scope "col"} (c/tagged "elements.table-th" "columnheader" "Id")) "Id")
                                 (c/el "th" {:scope "col"} "Total")))
          (c/el "tbody" {}
                (c/el "tr" (c/tagged "elements.table-row" "row" "")
                      (c/el "td" (c/tagged "elements.table-cell" "cell" "1") "1") (c/el "td" {} "$10"))
                (c/el "tr" {} (c/el "td" {} "2") (c/el "td" {} "$20"))))
    "Table named by caption; header/row/cell identities tagged on inner elements."]
   ["table-th" "columnheader" "Id" nil "The first column header of the table above."]
   ["table-row" "row" "" nil "The first body row of the table above: a row computes NO name from its cells."]
   ["table-cell" "cell" "1" nil "The first cell of the table above."]
   ["list-ul" "list" ""
    (c/el "ul" (merge {:data-testid "el.list-ul"} (c/tagged "elements.list-ul" "list" ""))
          (c/el "li" (c/tagged "elements.list-item" "listitem" "") "First") (c/el "li" {} "Second"))
    "Unordered list; items are listitems."]
   ["list-item" "listitem" "" nil "The first item of the list above: a listitem computes NO name from its content."]
   ["list-ol" "list" ""
    (c/el "ol" (merge {:data-testid "el.list-ol"} (c/tagged "elements.list-ol" "list" "")) (c/el "li" {} "Step one") (c/el "li" {} "Step two"))
    "Ordered list."]
   ["details" "group" ""
    (c/el "details" (merge {:data-testid "el.details"} (c/tagged "elements.details" "group" ""))
          (c/el "summary" (merge {:data-testid "el.summary"} (c/tagged "elements.summary" "DisclosureTriangle" "More")) "More")
          (c/el "p" {} "Hidden until opened."))
    "details is an unnamed group; the summary carries the name (measured)."]
   ["summary" "DisclosureTriangle" "More" nil "The summary: internal role name \"DisclosureTriangle\", named by content (measured, Chrome 154)."]
   ["dialog" "none" ""
    (c/el "dialog" (merge {:aria-label "Confirm" :data-testid "el.dialog"} (c/tagged "elements.dialog" "none" "")) (c/el "p" {} "Are you sure?"))
    "A CLOSED <dialog>: in the DOM, not in the accessibility tree — role none, no name, though it has aria-label. Open it and it is a dialog named Confirm."]
   ["card" "article" "Card one"
    (c/el "article" (merge {:aria-labelledby "card-one-title" :data-testid "el.card"} (c/tagged "elements.card" "article" "Card one"))
          (c/el "h2" {:id "card-one-title"} "Card one") (c/el "p" {} "A card is an article named by its heading."))
    "An article card named by aria-labelledby."]
   ["heading" "heading" "Kinds"
    (c/el "h2" (merge {:data-testid "el.heading"} (c/tagged "elements.heading" "heading" "Kinds")) "Kinds")
    "A heading; name from content."]
   ["image" "image" "Company logo"
    (c/el "img" (merge {:src "data:image/svg+xml,%3Csvg xmlns='http://www.w3.org/2000/svg' width='8' height='8'/%3E" :alt "Company logo" :data-testid "el.image"} (c/tagged "elements.image" "image" "Company logo")) nil)
    "An image named by alt; Chrome reports the ARIA 1.2 synonym \"image\"."]])

(def cases
  (c/check-cases!
   (vec (for [[slug role name _ note] kinds]
          {:case (str "elements." slug) :page :elements :element (str "elements." slug)
           :strategy :testid :support :supported :ref nil
           :binding (if (#{"input-radio-large" "table-th" "table-row" "table-cell" "list-item" "summary"} slug)
                      ;; inner/sibling elements: the control's own handle
                      ({"input-radio-large" {:id "in-radio-l"}
                        "table-th" {:css "[data-testid='el.table'] thead th:first-child"}
                        "table-row" {:css "[data-testid='el.table'] tbody tr:first-child"}
                        "table-cell" {:css "[data-testid='el.table'] tbody tr:first-child td:first-child"}
                        "list-item" {:css "[data-testid='el.list-ul'] li:first-child"}
                        "summary" {:testid "el.summary"}} slug)
                      {:testid (str "el." slug)})
           :role role :name name :note note}))))

(defn html []
  (c/page-shell
   {:title "Element kinds"
    :cases cases
    :body (str "<p>Every control kind once, tagged with the computed role and accessible name Chrome reports for it. The self-check reads both live and compares.</p>\n"
               (apply str (for [[slug _ _ markup note] kinds :when markup]
                            (str "<div class=\"sl-kind\" data-sl-kind=\"" slug "\"><p class=\"sl-note\">" (c/esc slug) " — " (c/esc note) "</p>" markup "</div>\n"))))}))
