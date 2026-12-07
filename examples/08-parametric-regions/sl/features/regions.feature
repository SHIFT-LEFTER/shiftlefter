Feature: Parametric regions

  Two named locations whose URLs carry values no feature file types: Item
  (/playground/items/:id — one item, whichever id) and Docs
  (/playground/docs/* — the docs index and everything beneath it). The feature
  never spells an id or a nested path. It reaches the pages the way a user
  does and asserts the REGION it landed on.

  Scenario: An item page is reached by affordance, never by a typed URL
    When :user/visitor opens the browser to Items
    Then :user/visitor should be on Items
    # Nothing here fills Item's :id, so navigating straight to Item would be
    # a planning error (see ../counterexample/). The link IS the way there.
    When :user/visitor clicks Items.item[7].link
    Then :user/visitor should be on Item
    And :user/visitor should see Item.heading with text 'Item 7'
    # `exactly` still compares one URL character by character: the literal
    # says WHICH item; the region assertion above says only that it is one.
    And :user/visitor should be on exactly 'http://localhost:9093/playground/items/7'

  Scenario: A splat region covers its index and every page beneath it
    # A trailing `*` names a region, not a page, so `opens the browser to
    # Docs` would be the same planning error — the index is opened by its
    # literal path (relative to the interface's :base-url).
    When :user/visitor opens the browser to '/playground/docs'
    Then :user/visitor should be on Docs
    And :user/visitor should see Docs.heading with text 'Docs'
    When :user/visitor clicks Docs.guide-link
    Then :user/visitor should be on Docs
    And :user/visitor should see Docs.heading with text 'Intro'
