package zrx.zeroxware.systemapps

import zrx.zeroxware.app.Txt

/**
 * The About phone spec rows, shared by the app and the hook (no Xposed classes here: the app
 * cannot load them). Each text lives hex-encoded in [Row.key]: root writes it through a shell
 * command, and hex keeps spaces, quotes and Cyrillic out of it. Empty or missing keeps vivo's.
 */
object AboutSpecs {
    /** [ids]: every Settings row id this spec can appear under; vivo picks one per device. */
    class Row(val ids: List<String>, name: String, val title: Txt) {
        constructor(id: String, name: String, title: Txt) : this(listOf(id), name, title)
        val key = "zeroxware_about_spec_$name"
    }

    val rows = listOf(
        Row("product_model", "model", Txt("Модель", "Model")),
        Row("device_info_cpu", "cpu", Txt("Процессор", "Processor")),
        Row("device_info_ram", "ram", Txt("ОЗУ", "RAM")),
        Row("device_info_storage", "storage", Txt("Память телефона", "Storage")),
        Row("device_info_storage_compress", "compress", Txt("Сжатие памяти", "Memory compression")),
        // The chip row has a controller per chip family, chosen by vendor properties:
        // X300 shows image_v2 (persist.vivo.displayic.software), X300 Pro image_blue (imagingic.ver).
        Row(
            listOf(
                "device_info_chip_image_v2", "device_info_chip_image_blue", "device_info_chip",
                "device_info_chip_display", "device_info_chip_v1",
            ),
            "chip", Txt("Чип", "Chip"),
        ),
        Row("device_info_battery", "battery", Txt("Ёмкость батареи", "Battery capacity")),
    )

    fun encode(text: String) = text.toByteArray().toHexString()

    fun decode(value: String?): String? {
        if (value.isNullOrEmpty()) return null
        return runCatching { value.hexToByteArray().decodeToString() }.getOrNull()
    }
}
