Feature: Held scenarios earn nothing

  @blocked=sl-0000
  Scenario: A bot reads the reports (expected to fail)
    Given :bot opens the browser to Reports
    Then :bot should see Reports.table

  @wip
  Scenario: A guest reads the reports (work in progress)
    Given :guest opens the browser to Reports
    Then :guest should see Reports.table
