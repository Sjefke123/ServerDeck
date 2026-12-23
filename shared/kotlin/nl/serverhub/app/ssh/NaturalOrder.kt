package nl.serverhub.app.ssh

/** "foto 2" vóór "foto 10", zonder onderscheid tussen hoofd- en kleine letters. */
object NaturalOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var i = 0; var j = 0
        while (i < a.length && j < b.length) {
            if (a[i].isDigit() && b[j].isDigit()) {
                val si = i; val sj = j; while (i < a.length && a[i].isDigit()) i++; while (j < b.length && b[j].isDigit()) j++
                val x = a.substring(si, i).trimStart('0'); val y = b.substring(sj, j).trimStart('0')
                val c = if (x.length != y.length) x.length - y.length else x.compareTo(y); if (c != 0) return c
            } else { val c = a[i].lowercaseChar().compareTo(b[j].lowercaseChar()); if (c != 0) return c; i++; j++ }
        }
        return (a.length - i) - (b.length - j)
    }
}
