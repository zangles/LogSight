package io.github.zangles.logsight.parser

/**
 * A log with the shapes found in real Laravel logs. Built in code because the spaces at the end of
 * the lines matter (they say whether there is a context or an extra) and editors strip them.
 */
object SampleLog {

    val exceptionContext = listOf(
        """{"exception":"[object] (InvalidArgumentException(code: 0): Log [missing] is not defined. at /var/www/html/vendor/laravel/framework/src/Illuminate/Log/LogManager.php:232)""",
        "[stacktrace]",
        """#0 /var/www/html/vendor/laravel/framework/src/Illuminate/Log/LogManager.php(137): Illuminate\\Log\\LogManager->resolve('missing', NULL)""",
        """#1 /var/www/html/app/Services/FacturaService.php(88): Illuminate\\Log\\LogManager->channel('missing')""",
        """#2 [internal function]: App\\Services\\FacturaService->generar(Object(App\\Models\\Factura))""",
        "#3 {main}",
        "\"}",
    ).joinToString("\n")

    val lines = listOf(
        "PHP Warning:  something printed before the first entry",
        """[2026-12-17 10:41:55] facturacion.INFO: Factura generada {"factura_id":1234,"cliente":{"id":7,"nombre":"Cliente Demo"},"monto":1500.50} """,
        """[2026-12-17 10:41:58.123456] action/actions_customer.INFO: Cambio de estado {"id":5,"estado":"pagada"} {"uid":"a1b2c3"}""",
        "[2026-12-17 10:42:00] clientes.WARNING: Sin contexto  ",
        "[2026-12-17 10:42:01] laravel.ERROR: Log [missing] is not defined. $exceptionContext ",
        "[2026-12-17T10:43:00.000000+00:00] app.dotted.channel.DEBUG: Mensaje",
        """en dos líneas {"ñandú":"sí"} """,
    )

    fun text(lineBreak: String = "\n"): String = lines.joinToString(lineBreak, postfix = lineBreak)
}
