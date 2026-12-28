package com.wangzan101.mika.calls

import androidx.annotation.StringRes
import com.wangzan101.mika.R
import com.wangzan101.mika.core.calls.PhoneCallScene

/**
 * Things the other party often asks about in various outbound calls. When a dial task carries a category (a call template with a category applied), add a line to the call prompt,
 * so Claire thinks through the answers first; for info the owner didn't give, honestly say unsure or confirm later, never make it up. Prompts come in only Chinese and English (same as [CallPolicy.prompt]),
 * category names in the UI use string resources.
 */
internal object CallScenes {
    private val zh = mapOf(
        PhoneCallScene.Restaurant to "party size, which day and time, private room or main hall, dietary restrictions, whether a deposit or minimum spend is required",
        PhoneCallScene.Salon to "which service, a specific staff member, arrival time, whether they've been before",
        PhoneCallScene.Hotel to "order number or booker's name, check-in and check-out dates, room type, whether rescheduling or cancelling costs anything",
        PhoneCallScene.Delivery to "tracking number, delivery address, recipient and phone, when someone is home, whether it can go in a parcel locker or pickup point",
        PhoneCallScene.Clinic to "what the visit is for, first visit or follow-up, which day works, whether to book right away",
        PhoneCallScene.Cancellation to "account or registered phone number, why cancelling, they may offer a retention discount, refund method",
        PhoneCallScene.Repair to "exact address and room number, what the problem is, when a visit is convenient, call-out fee and materials cost",
        PhoneCallScene.CarService to "license plate, car model, mileage, which services, arrival time at the shop, whether pickup/drop-off is needed",
    )
    private val en = mapOf(
        PhoneCallScene.Restaurant to "party size, date and arrival time, private room or main hall, dietary needs, deposit or minimum spend",
        PhoneCallScene.Salon to "which service, a preferred stylist, arrival time, whether you have been there before",
        PhoneCallScene.Hotel to "booking number or guest name, check-in and check-out dates, room type, fees for changing or cancelling",
        PhoneCallScene.Delivery to "tracking number, delivery address, recipient name and phone, when someone is home, whether a locker or pickup point is fine",
        PhoneCallScene.Clinic to "what the visit is for, first or follow-up visit, which day suits, whether to book right away",
        PhoneCallScene.Cancellation to "account or registered phone number, the reason for cancelling, a retention offer, how a refund is paid",
        PhoneCallScene.Repair to "exact address and unit, what the problem is, when someone can be home, call-out and parts fees",
        PhoneCallScene.CarService to "plate number, car model, mileage, which services, arrival time, whether pick-up and drop-off is needed",
    )

    fun commonAsksZh(scene: PhoneCallScene): String =
        "On this kind of call the other party often asks about: ${zh.getValue(scene)}. Have answers ready; never invent details not in the goal or background — honestly say unsure or confirm later."

    fun commonAsksEn(scene: PhoneCallScene): String =
        "On this kind of call the other party often asks about: ${en.getValue(scene)}. Have answers ready; never invent details " +
            "that are not in the goal or background, and say you are not sure or will confirm later instead."

    @StringRes fun label(scene: PhoneCallScene): Int = when (scene) {
        PhoneCallScene.Restaurant -> R.string.call_scene_restaurant
        PhoneCallScene.Salon -> R.string.call_scene_salon
        PhoneCallScene.Hotel -> R.string.call_scene_hotel
        PhoneCallScene.Delivery -> R.string.call_scene_delivery
        PhoneCallScene.Clinic -> R.string.call_scene_clinic
        PhoneCallScene.Cancellation -> R.string.call_scene_cancellation
        PhoneCallScene.Repair -> R.string.call_scene_repair
        PhoneCallScene.CarService -> R.string.call_scene_car_service
    }
}
