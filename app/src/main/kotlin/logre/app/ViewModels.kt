package logre.app

import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import logre.app.data.Session
import logre.app.dog.BodyViewModel
import logre.app.dog.DogViewModel
import logre.app.food.FoodViewModel
import logre.app.household.HouseholdViewModel
import logre.app.start.StartViewModel
import logre.app.today.TodayViewModel

private val CreationExtras.app get() = this[APPLICATION_KEY] as LogreApplication

/** Builds the view models, so that no part of the app has to know [LogreApplication]. */
internal object ViewModels {
    val start = viewModelFactory { initializer { StartViewModel(app.households, createSavedStateHandle()) } }

    fun version(session: Session) = viewModelFactory { initializer { VersionViewModel(app.versions, session) } }

    val today =
        viewModelFactory {
            initializer {
                TodayViewModel(
                    app.sessions,
                    app.dogs,
                    app.meals,
                    app.events,
                    app.members,
                    app.closedNotices,
                    app.contacts,
                    app.clock,
                    createSavedStateHandle(),
                )
            }
        }

    val dogs =
        viewModelFactory {
            initializer { DogViewModel(app.sessions, app.dogs, app.contacts, app.clock, createSavedStateHandle()) }
        }

    val food =
        viewModelFactory {
            initializer { FoodViewModel(app.sessions, app.dogs, app.contacts, app.clock, createSavedStateHandle()) }
        }

    val body =
        viewModelFactory {
            initializer {
                BodyViewModel(
                    app.sessions,
                    app.dogs,
                    app.bodyChecks,
                    app.contacts,
                    app.clock,
                    createSavedStateHandle(),
                )
            }
        }

    val household =
        viewModelFactory {
            initializer {
                HouseholdViewModel(
                    app.sessions,
                    app.members,
                    app.contacts,
                    app.clock,
                    createSavedStateHandle(),
                )
            }
        }
}
