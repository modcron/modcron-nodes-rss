# The XML namespace limit is off

With the limit off, JDOM keeps every namespace it has seen while the plugin runs, so feeds that keep declaring new ones add up in the heap (read from the code, not measured; 30 December 2026). The nodes read feeds the same way with ROME 2.1.0.
