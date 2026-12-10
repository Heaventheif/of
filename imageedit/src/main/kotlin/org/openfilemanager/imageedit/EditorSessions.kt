package org.openfilemanager.imageedit

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class EditorSessions : ViewModel() {

    private class StoreOwner : ViewModelStoreOwner {
        override val viewModelStore = ViewModelStore()
    }

    private val slot = SessionSlot<StoreOwner>(
        create = { StoreOwner() },
        dispose = { it.viewModelStore.clear() },
        later = { block -> viewModelScope.launch { delay(TEARDOWN_GRACE_MS); block() } }
    )

    fun ownerFor(session: Long): ViewModelStoreOwner = slot.open(session)

    fun release(session: Long) = slot.release(session)

    override fun onCleared() {
        slot.closeNow()
        super.onCleared()
    }

    private companion object {
        const val TEARDOWN_GRACE_MS = 1_000L
    }
}
