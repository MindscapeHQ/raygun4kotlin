package com.raygun.kotlin

import java.util.Collections

/**
 * Explicit environment information; constructing this value does not inspect the host.
 * Memory values are megabytes, disk values gigabytes, and UTC offset hours.
 * Leave unavailable properties null. Browser version is the full user-agent string
 * described by the ingestion API, not only a numeric browser version.
 */
public class EnvironmentData(
    public val processorCount: Int? = null,
    public val osVersion: String? = null,
    public val windowBoundsWidth: Int? = null,
    public val windowBoundsHeight: Int? = null,
    public val browserWidth: Int? = null,
    public val browserHeight: Int? = null,
    public val screenWidth: Int? = null,
    public val screenHeight: Int? = null,
    public val resolutionScale: Double? = null,
    public val colorDepth: Int? = null,
    public val currentOrientation: String? = null,
    public val cpu: String? = null,
    public val packageVersion: String? = null,
    public val architecture: String? = null,
    public val deviceManufacturer: String? = null,
    public val model: String? = null,
    public val totalPhysicalMemory: Double? = null,
    public val availablePhysicalMemory: Double? = null,
    public val totalVirtualMemory: Double? = null,
    public val availableVirtualMemory: Double? = null,
    diskSpaceFree: List<Double>? = null,
    public val deviceName: String? = null,
    public val locale: String? = null,
    public val utcOffset: Double? = null,
    public val browser: String? = null,
    public val browserName: String? = null,
    public val browserVersion: String? = null,
    public val platform: String? = null,
) {
    /** A defensive read-only copy, so later caller mutation cannot change disk values. */
    public val diskSpaceFree: List<Double>? = diskSpaceFree?.let { Collections.unmodifiableList(ArrayList(it)) }
}
