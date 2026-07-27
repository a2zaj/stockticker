package com.example.stockticker;

/**
 * A single stock quote snapshot: current price, absolute change, and percent change
 * since previous close.
 */
public record Quote(double price, double change, double percentChange) {}
