package io.github.uniquejava.bloodwing.ide.run

import com.intellij.openapi.components.BaseState
import com.intellij.openapi.components.Service
import com.intellij.openapi.components.SimplePersistentStateComponent
import com.intellij.openapi.components.State
import com.intellij.openapi.components.Storage
import com.intellij.openapi.components.service
import com.intellij.openapi.options.BoundConfigurable
import com.intellij.ui.dsl.builder.bindSelected
import com.intellij.ui.dsl.builder.panel

@Service(Service.Level.APP)
@State(name = "BloodwingRunSettings", storages = [Storage("bloodwing.xml")])
internal class BloodRunSettings : SimplePersistentStateComponent<BloodRunSettings.Options>(Options()) {
    class Options : BaseState() {
        var keepToolbarSelection by property(false)
    }
}

internal class BloodConfigurable : BoundConfigurable("Blood") {
    override fun createPanel() = panel {
        group("Run configurations") {
            row {
                checkBox("Keep toolbar selection when running from the gutter")
                    .bindSelected(service<BloodRunSettings>().state::keepToolbarSelection)
                    .comment("Run a Blood program or test without changing Current File or the selected run configuration.")
            }
        }
    }
}
