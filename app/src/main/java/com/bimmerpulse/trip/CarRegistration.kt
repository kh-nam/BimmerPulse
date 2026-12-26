package com.bimmerpulse.trip

import android.companion.AssociationInfo
import android.companion.AssociationRequest
import android.companion.BluetoothDeviceFilter
import android.companion.CompanionDeviceManager
import android.content.Context
import android.content.IntentSender
import com.bimmerpulse.domain.model.BluetoothDeviceModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The car (its head unit) whose Bluetooth connection starts a trip. */
data class RegisteredCar(val name: String, val address: String)

/**
 * Registers the car's head unit with the system as a companion device and asks to be told when it connects
 * ([CarPresenceService]). The system keeps the registration, so there is nothing to persist here.
 * At most one car is registered; registering another replaces it.
 *
 * @param nameOf the paired device name for an address (the system's display name is not always set).
 */
class CarRegistration(context: Context, private val nameOf: (address: String) -> String?) {

    private val appContext = context.applicationContext
    private val cdm: CompanionDeviceManager? = appContext.getSystemService(CompanionDeviceManager::class.java)

    private val _car = MutableStateFlow<RegisteredCar?>(null)
    val car: StateFlow<RegisteredCar?> = _car.asStateFlow()

    /** The device can't register companion devices at all. */
    val isSupported: Boolean get() = cdm != null

    init {
        refresh()
    }

    /** Re-reads the registration from the system (e.g. after the Bluetooth permission was granted). */
    fun refresh() {
        _car.value = associations().firstNotNullOfOrNull { it.toCar() }
    }

    /**
     * Registers [device] as the car. The system asks the user to confirm: [onConfirmationNeeded] gets the dialog
     * to launch. [onResult] gets null on success, or why it failed.
     */
    fun register(
        device: BluetoothDeviceModel,
        onConfirmationNeeded: (IntentSender) -> Unit,
        onResult: (error: String?) -> Unit
    ) {
        val manager = cdm ?: return onResult("This phone doesn't support automatic connection to a car.")
        unregister()
        val request = AssociationRequest.Builder()
            .addDeviceFilter(BluetoothDeviceFilter.Builder().setAddress(device.address).build())
            .setSingleDevice(true)
            .build()
        manager.associate(request, appContext.mainExecutor, object : CompanionDeviceManager.Callback() {
            override fun onAssociationPending(intentSender: IntentSender) = onConfirmationNeeded(intentSender)

            override fun onAssociationCreated(associationInfo: AssociationInfo) {
                val address = associationInfo.address() ?: device.address
                try {
                    manager.startObservingDevicePresence(address)
                } catch (e: RuntimeException) {
                    onResult("Couldn't set up the car connection: ${e.message}")
                    refresh()
                    return
                }
                refresh()
                onResult(null)
            }

            override fun onFailure(error: CharSequence?) = onResult(error?.toString() ?: "Couldn't register the car. Try again.")
        })
    }

    /** Forgets the car: no more trips start by themselves. */
    fun unregister() {
        val manager = cdm ?: return
        for (association in associations()) {
            association.address()?.let { address ->
                try {
                    manager.stopObservingDevicePresence(address)
                } catch (_: RuntimeException) {
                    // Was not observed (e.g. the earlier registration never completed).
                }
            }
            manager.disassociate(association.id)
        }
        refresh()
    }

    private fun associations(): List<AssociationInfo> = try {
        cdm?.myAssociations.orEmpty()
    } catch (_: RuntimeException) {
        emptyList()
    }

    private fun AssociationInfo.address(): String? = deviceMacAddress?.toString()?.uppercase()

    private fun AssociationInfo.toCar(): RegisteredCar? {
        val address = address() ?: return null
        val name = nameOf(address) ?: displayName?.toString() ?: address
        return RegisteredCar(name, address)
    }
}
