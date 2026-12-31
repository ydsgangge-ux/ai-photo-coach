package com.customcamera.app.settings

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.text.InputType
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.preference.EditTextPreference
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceManager
import androidx.preference.SwitchPreferenceCompat
import com.customcamera.app.BuildConfig
import com.customcamera.app.R
import com.customcamera.app.camera.CameraDiagnosticsStore
import com.customcamera.app.coach.cloud.CloudPresets
import com.customcamera.app.databinding.ActivitySettingsBinding
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Hosts [SettingsFragment] under a Material toolbar. */
class SettingsActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.toolbar.setNavigationOnClickListener { finish() }
    }
}

/**
 * Preference screen backed by res/xml/preferences.xml. The viewfinder reads
 * the same SharedPreferences through [AppSettings] and rebinds on return.
 */
class SettingsFragment : PreferenceFragmentCompat() {

    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        val granted = result.values.any { it }
        findPreference<SwitchPreferenceCompat>(AppSettings.Keys.LOCATION)?.isChecked = granted
        if (!granted) Toast.makeText(requireContext(), R.string.permission_location_denied, Toast.LENGTH_LONG).show()
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        setPreferencesFromResource(R.xml.preferences, rootKey)

        findPreference<Preference>(KEY_VERSION)?.summary = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"

        findPreference<ListPreference>(AppSettings.Keys.LANGUAGE)?.apply {
            value = AppSettings(requireContext()).language
            setOnPreferenceChangeListener { _, newValue ->
                AppLanguage.set(requireContext(), newValue as String)
                true
            }
        }
        setupCloudPreferences()

        findPreference<SwitchPreferenceCompat>(AppSettings.Keys.LOCATION)?.setOnPreferenceChangeListener { _, newValue ->
            if (newValue == true && !hasLocationPermission()) {
                // Turn the switch on only after the user grants permission.
                locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                false
            } else {
                true
            }
        }

        findPreference<Preference>(KEY_PRIVACY)?.setOnPreferenceClickListener {
            openUrl(getString(R.string.privacy_url))
            true
        }
        findPreference<Preference>(KEY_LICENSES)?.setOnPreferenceClickListener {
            MaterialAlertDialogBuilder(requireContext())
                .setTitle(R.string.pref_licenses)
                .setMessage(R.string.licenses_body)
                .setPositiveButton(R.string.close, null)
                .show()
            true
        }
        findPreference<Preference>(KEY_DIAGNOSTICS)?.setOnPreferenceClickListener {
            showDiagnostics()
            true
        }
        findPreference<Preference>(KEY_RESET)?.setOnPreferenceClickListener {
            confirmReset()
            true
        }
    }

    override fun onViewCreated(view: android.view.View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        // Edge-to-edge (enforced at targetSdk 35+): keep the last rows clear of the navigation bar.
        listView.clipToPadding = false
        ViewCompat.setOnApplyWindowInsetsListener(listView) { v, insets ->
            v.updatePadding(bottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom)
            insets
        }
    }

    /** Provider presets fill the URL and model; the key is a password field stored on-device. */
    private fun setupCloudPreferences() {
        val settings = AppSettings(requireContext())
        val providerPref = findPreference<ListPreference>(AppSettings.Keys.CLOUD_PROVIDER)
        val basePref = findPreference<EditTextPreference>(AppSettings.Keys.CLOUD_BASE_URL)
        val modelPref = findPreference<EditTextPreference>(AppSettings.Keys.CLOUD_MODEL)
        val keyPref = findPreference<EditTextPreference>(AppSettings.Keys.CLOUD_KEY)

        val preset = CloudPresets.byId(settings.cloudProvider)
        // Upgrade model names saved by earlier builds to the current presets.
        val oldModels = setOf(
            "qwen-vl-plus", "glm-4v-flash", "moonshot-v1-8k-vision-preview",
            "MiniMax-VL-01", "hunyuan-vision", "deepseek-chat",
        )
        if (preset != null && settings.cloudModel in oldModels) {
            settings.cloudBaseUrl = preset.baseUrl
            settings.cloudModel = preset.model
        }
        providerPref?.apply {
            value = settings.cloudProvider
            setOnPreferenceChangeListener { _, newValue ->
                val next = CloudPresets.byId(newValue as String) ?: return@setOnPreferenceChangeListener true
                val old = CloudPresets.byId(settings.cloudProvider)
                val currentBase = settings.cloudBaseUrl
                val currentModel = settings.cloudModel
                if (currentBase.isBlank() || currentBase == old?.baseUrl) {
                    settings.cloudBaseUrl = next.baseUrl
                    basePref?.text = next.baseUrl
                }
                if (currentModel.isBlank() || currentModel == old?.model) {
                    settings.cloudModel = next.model
                    modelPref?.text = next.model
                }
                true
            }
        }
        basePref?.apply {
            text = settings.cloudBaseUrl.ifBlank { preset?.baseUrl.orEmpty() }
            setOnPreferenceChangeListener { _, value ->
                settings.cloudBaseUrl = value as String
                true
            }
        }
        modelPref?.apply {
            text = settings.cloudModel.ifBlank { preset?.model.orEmpty() }
            setOnPreferenceChangeListener { _, value ->
                settings.cloudModel = value as String
                true
            }
        }
        keyPref?.apply {
            val masked = "••••••••"
            text = settings.cloudApiKey
            summary = if (settings.cloudApiKey.isNotBlank()) masked else getString(R.string.pref_cloud_key_summary)
            setOnBindEditTextListener { edit ->
                edit.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            }
            setOnPreferenceChangeListener { preference, value ->
                val key = (value as String).trim()
                settings.cloudApiKey = key
                preference.summary = if (key.isNotBlank()) masked else getString(R.string.pref_cloud_key_summary)
                true
            }
        }
    }

    private fun hasLocationPermission(): Boolean {
        val ctx = requireContext()
        return ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    }

    private fun confirmReset() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.pref_reset)
            .setNegativeButton(R.string.cancel, null)
            .setPositiveButton(R.string.pref_reset) { _, _ ->
                PreferenceManager.getDefaultSharedPreferences(requireContext()).edit { clear() }
                PreferenceManager.setDefaultValues(requireContext(), R.xml.preferences, true)
                AppLanguage.apply(requireContext())
                findPreference<ListPreference>(AppSettings.Keys.LANGUAGE)?.value = AppSettings(requireContext()).language
                onCreatePreferences(null, null)
                Toast.makeText(requireContext(), R.string.pref_reset_done, Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun showDiagnostics() {
        val report = CameraDiagnosticsStore.report ?: getString(R.string.diagnostics_empty)
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(R.string.diagnostics_title)
            .setMessage(report)
            .setPositiveButton(R.string.diagnostics_copy) { _, _ ->
                val clipboard = requireContext().getSystemService(ClipboardManager::class.java)
                clipboard?.setPrimaryClip(ClipData.newPlainText(getString(R.string.diagnostics_title), report))
                Toast.makeText(requireContext(), R.string.diagnostics_copied, Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton(R.string.close, null)
            .show()
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(requireContext(), R.string.no_app_for_action, Toast.LENGTH_SHORT).show()
        }
    }

    companion object {
        private const val KEY_VERSION = "about_version"
        private const val KEY_PRIVACY = "about_privacy"
        private const val KEY_LICENSES = "about_licenses"
        private const val KEY_DIAGNOSTICS = "about_diagnostics"
        private const val KEY_RESET = "action_reset"
    }
}
