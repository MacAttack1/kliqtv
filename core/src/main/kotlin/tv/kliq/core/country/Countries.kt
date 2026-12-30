package tv.kliq.core.country

data class Country(val code: String, val name: String) {
    /** Regional-indicator pair, drawn as a flag by the system emoji font. */
    val flag: String get() = code.map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")
}

/** Country list generated from the public-domain iptv-org/database data set. */
object Countries {
    /** Offered first in onboarding, before the full alphabetical list. */
    val popular = listOf("US", "GB", "CA", "AU", "DE", "FR", "ES", "IT", "MX", "BR", "IN", "IE", "NL", "PT")

    val all: List<Country> by lazy {
        DATA.split('|').map { Country(it.substring(0, 2), it.substring(2)) }
    }
    private val byCode by lazy { all.associateBy(Country::code) }
    val codes: Set<String> by lazy { byCode.keys }

    operator fun get(code: String): Country? = byCode[code.uppercase()]

    /** Matches names and codes. Accepts the everyday "UK" and "USA". */
    fun search(query: String): List<Country> {
        val q = query.trim()
        if (q.isEmpty()) return all
        val code = when (q.uppercase()) { "UK" -> "GB"; "USA" -> "US"; "UAE" -> "AE"; else -> q.uppercase() }
        return all.filter { it.name.contains(q, ignoreCase = true) || it.code == code }
            .sortedWith(compareBy({ it.code != code }, { !it.name.startsWith(q, ignoreCase = true) }, { it.name }))
    }

    private const val DATA =
        "AFAfghanistan|AXAland|ALAlbania|DZAlgeria|ASAmerican Samoa|ADAndorra|AOAngola|AIAnguilla|AQAntarctica|" +
        "AGAntigua and Barbuda|ARArgentina|AMArmenia|AWAruba|AUAustralia|ATAustria|AZAzerbaijan|BSBahamas|BHBahrain|" +
        "BDBangladesh|BBBarbados|BYBelarus|BEBelgium|BZBelize|BJBenin|BMBermuda|BTBhutan|BOBolivia|BQBonaire|" +
        "BABosnia and Herzegovina|BWBotswana|BVBouvet Island|BRBrazil|IOBritish Indian Ocean Territory|" +
        "VGBritish Virgin Islands|BNBrunei|BGBulgaria|BFBurkina Faso|BIBurundi|KHCambodia|CMCameroon|CACanada|" +
        "CVCape Verde|KYCayman Islands|CFCentral African Republic|TDChad|CLChile|CNChina|CXChristmas Island|" +
        "CCCocos (Keeling) Islands|COColombia|KMComoros|CKCook Islands|CRCosta Rica|HRCroatia|CUCuba|CWCuracao|" +
        "CYCyprus|CZCzech Republic|CDDemocratic Republic of the Congo|DKDenmark|DJDjibouti|DMDominica|" +
        "DODominican Republic|TLEast Timor|ECEcuador|EGEgypt|SVEl Salvador|GQEquatorial Guinea|EREritrea|EEEstonia|" +
        "ETEthiopia|FKFalkland Islands|FOFaroe Islands|FJFiji|FIFinland|FRFrance|GFFrench Guiana|PFFrench Polynesia|" +
        "TFFrench Southern Territories|GAGabon|GMGambia|GEGeorgia|DEGermany|GHGhana|GIGibraltar|GRGreece|GLGreenland|" +
        "GDGrenada|GPGuadeloupe|GUGuam|GTGuatemala|GGGuernsey|GNGuinea|GWGuinea-Bissau|GYGuyana|HTHaiti|" +
        "HMHeard Island and McDonald Islands|HNHonduras|HKHong Kong|HUHungary|ISIceland|INIndia|IDIndonesia|IRIran|" +
        "IQIraq|IEIreland|IMIsle of Man|ILIsrael|ITItaly|CIIvory Coast|JMJamaica|JPJapan|JEJersey|JOJordan|" +
        "KZKazakhstan|KEKenya|KIKiribati|XKKosovo|KWKuwait|KGKyrgyzstan|LALaos|LVLatvia|LBLebanon|LSLesotho|LRLiberia|" +
        "LYLibya|LILiechtenstein|LTLithuania|LULuxembourg|MOMacao|MGMadagascar|MWMalawi|MYMalaysia|MVMaldives|MLMali|" +
        "MTMalta|MHMarshall Islands|MQMartinique|MRMauritania|MUMauritius|YTMayotte|MXMexico|FMMicronesia|MDMoldova|" +
        "MCMonaco|MNMongolia|MEMontenegro|MSMontserrat|MAMorocco|MZMozambique|MMMyanmar|NANamibia|NRNauru|NPNepal|" +
        "NLNetherlands|NCNew Caledonia|NZNew Zealand|NINicaragua|NENiger|NGNigeria|NUNiue|NFNorfolk Island|" +
        "KPNorth Korea|MKNorth Macedonia|MPNorthern Mariana Islands|NONorway|OMOman|PKPakistan|PWPalau|PSPalestine|" +
        "PAPanama|PGPapua New Guinea|PYParaguay|PEPeru|PHPhilippines|PNPitcairn Islands|PLPoland|PTPortugal|" +
        "PRPuerto Rico|QAQatar|CGRepublic of the Congo|REReunion|RORomania|RURussia|RWRwanda|BLSaint Barthélemy|" +
        "SHSaint Helena|KNSaint Kitts and Nevis|LCSaint Lucia|MFSaint Martin|PMSaint Pierre and Miquelon|" +
        "VCSaint Vincent and the Grenadines|WSSamoa|SMSan Marino|STSao Tome and Principe|SASaudi Arabia|SNSenegal|" +
        "RSSerbia|SCSeychelles|SLSierra Leone|SGSingapore|SXSint Maarten|SKSlovakia|SISlovenia|SBSolomon Islands|" +
        "SOSomalia|ZASouth Africa|GSSouth Georgia and the South Sandwich Islands|KRSouth Korea|SSSouth Sudan|ESSpain|" +
        "LKSri Lanka|SDSudan|SRSuriname|SJSvalbard and Jan Mayen|SZSwaziland|SESweden|CHSwitzerland|SYSyria|TWTaiwan|" +
        "TJTajikistan|TZTanzania|THThailand|TGTogo|TKTokelau|TOTonga|TTTrinidad and Tobago|TNTunisia|TRTurkiye|" +
        "TMTurkmenistan|TCTurks and Caicos Islands|TVTuvalu|UMU.S. Minor Outlying Islands|VIU.S. Virgin Islands|" +
        "UGUganda|UAUkraine|AEUnited Arab Emirates|GBUnited Kingdom|USUnited States|UYUruguay|UZUzbekistan|VUVanuatu|" +
        "VAVatican City|VEVenezuela|VNVietnam|WFWallis and Futuna|EHWestern Sahara|YEYemen|ZMZambia|ZWZimbabwe"
}
