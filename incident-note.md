INC-2026-09-11: A Rs.5 water-can debit was incorrectly recorded as Rs.92,213.10.
Root cause: Amounts.java, original line 18, required two decimal places and skipped whole-rupee amounts.
The affected pattern occurred in 28 parsed SMS records representing 19 distinct transactions.
Corrected the amount regex to accept whole rupees; the regression test failed before the fix and passed afterwards.
The regression test guards this failure scenario; unseen amount formats require further coverage.