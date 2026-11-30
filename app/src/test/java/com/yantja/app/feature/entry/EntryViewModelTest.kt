package com.yantja.app.feature.entry

import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.yantja.app.core.data.AttachmentRepository
import com.yantja.app.core.data.EntryRepository
import com.yantja.app.core.data.JournalRepository
import com.yantja.app.core.database.YantjaDatabase
import com.yantja.app.core.location.PlaceLookup
import com.yantja.app.core.model.Entry
import com.yantja.app.core.model.Ids
import com.yantja.app.core.model.Location
import com.yantja.app.core.settings.SettingsRepository
import com.yantja.app.testing.MutableClock
import com.yantja.app.testing.eventually
import com.yantja.app.testing.inMemoryDatabase
import com.yantja.app.testing.testDataStore
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The entry screen's saving rules (docs/ARCHITECTURE.md, "Saving entries"). Room and the application scope run
 * on real threads here, so assertions wait for the database rather than advancing virtual time.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class EntryViewModelTest {
    private lateinit var database: YantjaDatabase
    private lateinit var entries: EntryRepository
    private lateinit var journals: JournalRepository
    private lateinit var applicationScope: CoroutineScope
    private val clock = MutableClock()
    private val store = ViewModelStore()
    private val settingsStore = testDataStore()

    @Before
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        database = inMemoryDatabase()
        entries = EntryRepository(database, clock)
        journals = JournalRepository(database, clock)
        applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    }

    @After
    fun tearDown() {
        store.clear()
        // onCleared() starts a final save on the application scope; let it finish before closing the database,
        // or it fails on a closed database and the error surfaces in whichever test runs next.
        runBlocking { applicationScope.coroutineContext.job.children.toList().joinAll() }
        applicationScope.cancel()
        database.close()
        Dispatchers.resetMain()
    }

    @Test
    fun newEntry_isNotStoredUntilTyped_thenAutosaves() = runBlocking {
        val viewModel = viewModel()
        val id = awaitEditing(viewModel).entry.id
        assertNull("opening the screen alone must not create a row", entries.get(id))

        viewModel.onBodyChange("Hello")
        viewModel.onBodyChange("Hello world")

        eventually { entries.get(id)?.body == "Hello world" }
        assertEquals("Journal", journals.observeJournals().first().single().name)
    }

    @Test
    fun newEntryWithPresetDate_isDatedThatDayAtTheCurrentTime() = runBlocking {
        val entry = awaitEditing(viewModel(date = "2019-07-04")).entry
        val local = entry.entryAt.atZone(entry.timeZone)
        val nowLocal = clock.instant().atZone(entry.timeZone)

        assertEquals(LocalDate.of(2019, 7, 4), local.toLocalDate())
        assertEquals(nowLocal.toLocalTime(), local.toLocalTime())
    }

    @Test
    fun leavingMidSentence_flushesThePendingSave() = runBlocking {
        val viewModel = viewModel()
        val id = awaitEditing(viewModel).entry.id

        viewModel.onBodyChange("Half a sent")
        // Leave before the debounce fires, as when the user backs out or the activity stops.
        store.clear()

        eventually { entries.get(id)?.body == "Half a sent" }
    }

    @Test
    fun flush_onStop_writesWithoutWaitingForDebounce() = runBlocking {
        val viewModel = viewModel()
        val id = awaitEditing(viewModel).entry.id

        viewModel.onBodyChange("Phone rang")
        viewModel.flush()

        eventually(timeoutMillis = 400) { entries.get(id)?.body == "Phone rang" }
    }

    @Test
    fun newEntryEmptiedAgain_isDiscardedOnClose() = runBlocking {
        val viewModel = viewModel()
        val id = awaitEditing(viewModel).entry.id

        viewModel.onBodyChange("x")
        eventually { entries.get(id) != null }
        viewModel.onBodyChange("")
        store.clear()

        eventually { entries.get(id) == null }
    }

    @Test
    fun existingEntryEmptied_goesToTrashInsteadOfBeingDeleted() = runBlocking {
        val existing = storedEntry("Something I wrote")
        val viewModel = viewModel(entryId = existing.id)
        awaitEditing(viewModel)

        viewModel.onBodyChange("")
        store.clear()

        eventually { entries.get(existing.id)?.deletedAt != null }
        assertEquals("", entries.get(existing.id)!!.body)
    }

    @Test
    fun openingAndClosingWithoutEdits_leavesEntryUntouched() = runBlocking {
        val existing = storedEntry("Unchanged")
        val viewModel = viewModel(entryId = existing.id)
        awaitEditing(viewModel)
        store.clear()

        Thread.sleep(700)
        assertEquals(existing.modifiedAt, entries.get(existing.id)!!.modifiedAt)
    }

    @Test
    fun metadataEdits_areSaved() = runBlocking {
        val existing = storedEntry("Trip notes", zone = "Australia/Adelaide")
        val other = journals.create("Travel", 0)
        val viewModel = viewModel(entryId = existing.id)
        awaitEditing(viewModel)

        viewModel.setDate(LocalDate.of(2025, 12, 24))
        viewModel.setTime(LocalTime.of(21, 0))
        viewModel.setTimeZone(ZoneId.of("Asia/Tokyo"))
        viewModel.setJournal(other.id)
        viewModel.toggleFavorite()
        viewModel.addTag("Japan")
        viewModel.addTag("japan")
        viewModel.flush()

        eventually { entries.get(existing.id)?.timeZone == ZoneId.of("Asia/Tokyo") }
        val saved = entries.get(existing.id)!!
        // Changing the zone keeps the wall-clock time: "it was 9 pm, in Tokyo".
        assertEquals(LocalDateTime.of(2025, 12, 24, 21, 0), saved.entryAt.atZone(saved.timeZone).toLocalDateTime())
        assertEquals(LocalDate.of(2025, 12, 24), saved.localDate)
        assertEquals(other.id, saved.journalId)
        assertTrue(saved.isFavorite)
        assertEquals(listOf("Japan"), saved.tags.map { it.name })
    }

    @Test
    fun undoAndRedo_inSourceMode_restoreTheBody() = runBlocking {
        val existing = storedEntry("First")
        val viewModel = viewModel(entryId = existing.id)
        awaitEditing(viewModel)
        viewModel.setMode(EditorMode.Source)

        viewModel.onBodyChange("First second")
        viewModel.undo()
        assertEquals("First", awaitEditing(viewModel).entry.body)
        viewModel.redo()
        assertEquals("First second", awaitEditing(viewModel).entry.body)
    }

    @Test
    fun existingEntry_opensForReading_newEntry_opensForEditing() = runBlocking {
        val existing = storedEntry("Written")
        assertEquals(EditorMode.Read, awaitEditing(viewModel(entryId = existing.id)).mode)
        store.clear()
        assertEquals(EditorMode.Rich, awaitEditing(viewModel()).mode)
    }

    @Test
    fun richEdits_flowIntoTheBody_andAreSaved() = runBlocking {
        val existing = storedEntry("* keep  this\n\nchange me")
        val viewModel = viewModel(entryId = existing.id)
        awaitEditing(viewModel)
        viewModel.setMode(EditorMode.Rich)

        val block = viewModel.editor.blocks.value[1]
        viewModel.editor.onTextChange(block.key, "changed", 7, 7, composing = false)
        viewModel.flush()

        // The untouched list item keeps its odd spacing; only the edited paragraph is regenerated.
        eventually { entries.get(existing.id)?.body == "* keep  this\n\nchanged" }
    }

    @Test
    fun openingInRichModeWithoutEdits_leavesImportedMarkdownUntouched() = runBlocking {
        val body = "Escaped\\. *emphasis*  \n__strong__\n\n* item\n"
        val existing = storedEntry(body)
        val viewModel = viewModel(entryId = existing.id)
        awaitEditing(viewModel)
        viewModel.setMode(EditorMode.Rich)
        viewModel.setMode(EditorMode.Read)
        store.clear()

        Thread.sleep(700)
        val saved = entries.get(existing.id)!!
        assertEquals(body, saved.body)
        assertEquals(existing.modifiedAt, saved.modifiedAt)
    }

    @Test
    fun switchingFromSourceToRich_reloadsTheEditor() = runBlocking {
        val existing = storedEntry("before")
        val viewModel = viewModel(entryId = existing.id)
        awaitEditing(viewModel)
        viewModel.setMode(EditorMode.Source)
        viewModel.onBodyChange("# after")
        viewModel.setMode(EditorMode.Rich)

        assertEquals("# after", viewModel.editor.toMarkdown())
    }

    @Test
    fun moveToTrash_trashesTheEntry() = runBlocking {
        val existing = storedEntry("Regret")
        val viewModel = viewModel(entryId = existing.id)
        awaitEditing(viewModel)

        viewModel.moveToTrash()

        assertTrue(awaitEditing(viewModel).trashed)
        eventually { entries.get(existing.id)?.deletedAt != null }
    }

    @Test
    fun missingEntry_showsNotFound() = runBlocking {
        val viewModel = viewModel(entryId = Ids.newId())
        eventually { viewModel.uiState.value != EntryUiState.Loading }
        assertEquals(EntryUiState.NotFound, viewModel.uiState.value)
    }

    @Test
    fun newEntry_goesIntoRequestedJournal() = runBlocking {
        journals.create("Personal", 0)
        val travel = journals.create("Travel", 0)
        val viewModel = viewModel(journalId = travel.id)

        assertEquals(travel.id, awaitEditing(viewModel).entry.journalId)
    }

    @Test
    fun setLocation_savesIt_andNullRemovesIt() = runBlocking {
        val existing = storedEntry("Somewhere")
        val viewModel = viewModel(entryId = existing.id)
        awaitEditing(viewModel)
        val place = Location(latitude = 35.0116, longitude = 135.7681, placeName = "Kyoto")

        viewModel.setLocation(place)
        viewModel.flush()
        eventually { entries.get(existing.id)?.location == place }

        viewModel.setLocation(Location())
        viewModel.flush()
        eventually { entries.get(existing.id)?.location == null }
    }

    @Test
    fun photoWithGpsAndAnotherDay_suggestsBoth_andAcceptingApplies() = runBlocking {
        // The clock says 2026-03-01; the photo was taken on 14 February in Vienna.
        val existing = storedEntry("Trip")
        val viewModel = viewModel(entryId = existing.id)
        awaitEditing(viewModel)

        viewModel.addPhotos(listOf(Uri.fromFile(photoWithExif(48.2085, 16.3721, "2026:02:14 18:30:00"))))
        eventually { awaitEditing(viewModel).photoSuggestion != null }
        val suggestion = awaitEditing(viewModel).photoSuggestion!!
        assertEquals(LocalDate.of(2026, 2, 14), suggestion.date)
        assertEquals(48.2085, suggestion.location!!.latitude!!, 1e-4)

        viewModel.acceptPhotoSuggestion()
        viewModel.flush()
        eventually { entries.get(existing.id)?.location?.hasCoordinates == true }
        val saved = entries.get(existing.id)!!
        assertEquals(LocalDate.of(2026, 2, 14), saved.localDate)
        assertNull(awaitEditing(viewModel).photoSuggestion)
    }

    @Test
    fun photoFromTheSameDay_withEntryAlreadyLocated_suggestsNothing() = runBlocking {
        val existing = entries.save(storedEntry("Here").copy(location = Location(1.0, 2.0)))
        val viewModel = viewModel(entryId = existing.id)
        awaitEditing(viewModel)

        viewModel.addPhotos(listOf(Uri.fromFile(photoWithExif(48.2, 16.3, "2026:03:01 09:00:00"))))
        eventually { awaitEditing(viewModel).attachments.isNotEmpty() && !awaitEditing(viewModel).addingPhotos }

        assertNull(awaitEditing(viewModel).photoSuggestion)
    }

    private fun photoWithExif(latitude: Double, longitude: Double, takenAt: String): File {
        val file = File.createTempFile("photo", ".jpg").apply { deleteOnExit() }
        // A 4 x 3 JPEG without metadata.
        file.writeBytes(javaClass.getResourceAsStream("/photos/tiny.jpg")!!.use { it.readBytes() })
        ExifInterface(file).apply {
            setLatLong(latitude, longitude)
            setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, takenAt)
            saveAttributes()
        }
        return file
    }
    private suspend fun storedEntry(body: String, zone: String = "UTC"): Entry {
        val journal = journals.defaultJournal("Journal")
        return entries.save(
            Entry(
                id = Ids.newId(),
                journalId = journal.id,
                body = body,
                entryAt = clock.instant(),
                timeZone = ZoneId.of(zone),
                createdAt = clock.instant(),
                modifiedAt = clock.instant(),
            ),
        )
    }

    private suspend fun awaitEditing(viewModel: EntryViewModel): EntryUiState.Editing {
        eventually { viewModel.uiState.value is EntryUiState.Editing }
        return viewModel.uiState.value as EntryUiState.Editing
    }

    private fun viewModel(entryId: String? = null, journalId: String? = null, date: String? = null): EntryViewModel {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T = EntryViewModel(
                savedStateHandle = SavedStateHandle(
                    mapOf("entryId" to entryId, "journalId" to journalId, "date" to date),
                ),
                entries = entries,
                journals = journals,
                attachments = AttachmentRepository(ApplicationProvider.getApplicationContext(), database, clock),
                placeLookup = PlaceLookup(
                    ApplicationProvider.getApplicationContext(),
                    SettingsRepository(settingsStore),
                ),
                clock = clock,
                applicationScope = applicationScope,
                defaultJournalName = "Journal",
            ) as T
        }
        return ViewModelProvider.create(store, factory)[EntryViewModel::class.java]
    }
}
