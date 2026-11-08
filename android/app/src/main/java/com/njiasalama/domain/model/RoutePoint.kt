package com.njiasalama.domain.model

import android.os.Parcel
import android.os.Parcelable

data class RoutePoint(
    val latitude: Double,
    val longitude: Double
) : Parcelable {
    constructor(parcel: Parcel) : this(
        parcel.readDouble(),
        parcel.readDouble()
    )

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeDouble(latitude)
        parcel.writeDouble(longitude)
    }

    override fun describeContents(): Int = 0

    companion object CREATOR : Parcelable.Creator<RoutePoint> {
        override fun createFromParcel(parcel: Parcel): RoutePoint = RoutePoint(parcel)
        override fun newArray(size: Int): Array<RoutePoint?> = arrayOfNulls(size)
    }
}