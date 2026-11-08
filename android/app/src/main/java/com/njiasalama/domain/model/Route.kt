package com.njiasalama.domain.model

import android.os.Parcel
import android.os.Parcelable

enum class SurfaceType {
    ROAD,
    GRAVEL
}

data class Route(
    val id: String,
    val name: String,
    val points: List<RoutePoint>,
    val surfaceType: SurfaceType,
    val distanceKm: Double,
    val dangerPins: List<DangerPin>
) : Parcelable {
    constructor(parcel: Parcel) : this(
        parcel.readString()!!,
        parcel.readString()!!,
        parcel.createTypedArrayList(RoutePoint.CREATOR) ?: emptyList(),
        SurfaceType.valueOf(parcel.readString()!!),
        parcel.readDouble(),
        parcel.createTypedArrayList(DangerPin.CREATOR) ?: emptyList()
    )

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeString(id)
        parcel.writeString(name)
        parcel.writeTypedList(points)
        parcel.writeString(surfaceType.name)
        parcel.writeDouble(distanceKm)
        parcel.writeTypedList(dangerPins)
    }

    override fun describeContents(): Int = 0

    companion object CREATOR : Parcelable.Creator<Route> {
        override fun createFromParcel(parcel: Parcel): Route = Route(parcel)
        override fun newArray(size: Int): Array<Route?> = arrayOfNulls(size)
    }
}