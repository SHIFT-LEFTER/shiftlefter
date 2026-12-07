Feature: Navigating straight to a parametric region is a planning error

  Item's region is /playground/items/:id. Nothing in this feature fills :id,
  so the first step cannot be planned: the run is held before any browser
  opens, and the error names the intent file. See it with
  `clj -M:counterexample` (a dry run — nothing to install, nothing opened).

  Scenario: Opening Item directly has no id to open
    When :user/visitor opens the browser to Item
    Then :user/visitor should see Item.heading with text 'Item 7'
