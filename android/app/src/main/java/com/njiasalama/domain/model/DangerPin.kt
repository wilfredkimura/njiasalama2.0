package com.njiasalama.domain.model

import android.os.Parcel
import android.os.Parcelable

enum class HazardType {
    POTHOLE,
    UNLIT_STREET,
    DANGEROUS_TRAFFIC,
    OTHER
}

data class DangerPin(
    val id: String,
    val title: String,
    val description: String,
    val latitude: Double,
    val longitude: Double,
    val type: HazardType,
    val reportedBy: String,
    val imageUrl: String? = null
) : Parcelable {
    constructor(parcel: Parcel) : this(
        parcel.readString()!!,
        parcel.readString()!!,
        parcel.readString()!!,
        parcel.readDouble(),
        parcel.readDouble(),
        HazardType.valueOf(parcel.readString()!!),
        parcel.readString()!!,
        parcel.readString()
    )

    override fun writeToParcel(parcel: Parcel, flags: Int) {
        parcel.writeString(id)
        parcel.writeString(title)
        parcel.writeString(description)
        parcel.writeDouble(latitude)
        parcel.writeDouble(longitude)
        parcel.writeString(type.name)
        parcel.writeString(reportedBy)
        parcel.writeString(imageUrl)
    }

    override fun describeContents(): Int = 0

    companion object CREATOR : Parcelable.Creator<DangerPin> {
        override fun createFromParcel(parcel: Parcel): DangerPin = DangerPin(parcel)
        override fun newArray(size: Int): Array<DangerPin?> = arrayOfNulls(size)
    }
}