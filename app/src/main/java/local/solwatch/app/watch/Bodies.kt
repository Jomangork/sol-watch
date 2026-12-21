package local.solwatch.app.watch

/**
 * d53: the solar system's bodies (id, name, kind, what they orbit), so an id like "messalina/a" or "seg/io:low" can be shown as words a
 * player would know: "Messalina (asteroid)", "Io low orbit (moon of Jupiter)". Copied from the live map's static data.
 */
object Bodies {
    class Body(val id: String, val name: String, val kind: String, val parent: String)

    private val table: Map<String, Body> by lazy {
        RAW.lineSequence().filter { it.isNotBlank() }.map { it.split('|') }.filter { it.size == 4 }
            .associate { it[0] to Body(it[0], it[1], it[2], it[3]) }
    }

    fun get(id: String): Body? = table[id]

    /** What a body is, in brackets: "(moon of Jupiter)", "(asteroid)", "(dwarf planet)"; nothing for a planet or the Sun. */
    fun kindNote(b: Body): String = when (b.kind) {
        "moon" -> " (moon of " + (table[b.parent]?.name ?: b.parent.replaceFirstChar { it.uppercase() }) + ")"
        "asteroid" -> " (asteroid)"
        "dwarf" -> " (dwarf planet)"
        else -> ""
    }

    /** The name of a place id of the form "body" or "body/site", or null when the body is unknown. The site letter follows the game's own naming ("Callisto B", "Ganymede C"): "Callisto B (moon of Jupiter)", "Messalina A (asteroid)". */
    fun place(id: String): String? {
        val body = get(id.substringBefore('/')) ?: return null
        val site = id.substringAfter('/', "")
        return body.name + (if (site.isEmpty()) "" else " " + site.uppercase()) + kindNote(body)
    }

    private const val RAW = """
sun|Sun|star|None
mercury|Mercury|planet|sun
venus|Venus|planet|sun
earth|Earth|planet|sun
moon|Moon|moon|earth
mars|Mars|planet|sun
phobos|Phobos|moon|mars
deimos|Deimos|moon|mars
vesta|Vesta|dwarf|sun
ceres|Ceres|dwarf|sun
jupiter|Jupiter|planet|sun
io|Io|moon|jupiter
europa|Europa|moon|jupiter
ganymede|Ganymede|moon|jupiter
callisto|Callisto|moon|jupiter
saturn|Saturn|planet|sun
titan|Titan|moon|saturn
enceladus|Enceladus|moon|saturn
uranus|Uranus|planet|sun
neptune|Neptune|planet|sun
triton|Triton|moon|neptune
pluto|Pluto|dwarf|sun
amalthea|Amalthea|moon|jupiter
thebe|Thebe|moon|jupiter
metis|Metis|moon|jupiter
himalia|Himalia|moon|jupiter
elara|Elara|moon|jupiter
pasiphae|Pasiphae|moon|jupiter
sinope|Sinope|moon|jupiter
lysithea|Lysithea|moon|jupiter
carme|Carme|moon|jupiter
ananke|Ananke|moon|jupiter
mimas|Mimas|moon|saturn
tethys|Tethys|moon|saturn
dione|Dione|moon|saturn
rhea|Rhea|moon|saturn
hyperion|Hyperion|moon|saturn
iapetus|Iapetus|moon|saturn
phoebe|Phoebe|moon|saturn
helene|Helene|moon|saturn
telesto|Telesto|moon|saturn
janus|Janus|moon|saturn
epimetheus|Epimetheus|moon|saturn
atlas|Atlas|moon|saturn
prometheus|Prometheus|moon|saturn
pandora|Pandora|moon|saturn
pan|Pan|moon|saturn
paaliaq|Paaliaq|moon|saturn
ariel|Ariel|moon|uranus
umbriel|Umbriel|moon|uranus
titania|Titania|moon|uranus
oberon|Oberon|moon|uranus
miranda|Miranda|moon|uranus
puck|Puck|moon|uranus
cordelia|Cordelia|moon|uranus
ophelia|Ophelia|moon|uranus
bianca|Bianca|moon|uranus
cressida|Cressida|moon|uranus
desdemona|Desdemona|moon|uranus
juliet|Juliet|moon|uranus
portia|Portia|moon|uranus
rosalind|Rosalind|moon|uranus
belinda|Belinda|moon|uranus
caliban|Caliban|moon|uranus
sycorax|Sycorax|moon|uranus
naiad|Naiad|moon|neptune
thalassa|Thalassa|moon|neptune
despina|Despina|moon|neptune
galatea|Galatea|moon|neptune
larissa|Larissa|moon|neptune
proteus|Proteus|moon|neptune
nereid|Nereid|moon|neptune
charon|Charon|moon|pluto
nix|Nix|moon|pluto
hydra|Hydra|moon|pluto
pallas|Pallas|asteroid|sun
juno|Juno|asteroid|sun
astraea|Astraea|asteroid|sun
hebe|Hebe|asteroid|sun
iris|Iris|asteroid|sun
flora|Flora|asteroid|sun
metis_9|9 Metis|asteroid|sun
hygiea|Hygiea|asteroid|sun
parthenope|Parthenope|asteroid|sun
victoria|Victoria|asteroid|sun
egeria|Egeria|asteroid|sun
irene|Irene|asteroid|sun
eunomia|Eunomia|asteroid|sun
psyche|Psyche|asteroid|sun
melpomene|Melpomene|asteroid|sun
fortuna|Fortuna|asteroid|sun
massalia|Massalia|asteroid|sun
kalliope|Kalliope|asteroid|sun
thalia|Thalia|asteroid|sun
themis|Themis|asteroid|sun
bellona|Bellona|asteroid|sun
amphitrite|Amphitrite|asteroid|sun
euphrosyne|Euphrosyne|asteroid|sun
circe|Circe|asteroid|sun
leukothea|Leukothea|asteroid|sun
atalante|Atalante|asteroid|sun
fides|Fides|asteroid|sun
laetitia|Laetitia|asteroid|sun
harmonia|Harmonia|asteroid|sun
daphne|Daphne|asteroid|sun
isis|Isis|asteroid|sun
eugenia|Eugenia|asteroid|sun
hestia|Hestia|asteroid|sun
aglaja|Aglaja|asteroid|sun
doris|Doris|asteroid|sun
pales|Pales|asteroid|sun
nemausa|Nemausa|asteroid|sun
europa_52|52 Europa|asteroid|sun
alexandra|Alexandra|asteroid|sun
melete|Melete|asteroid|sun
mnemosyne|Mnemosyne|asteroid|sun
concordia|Concordia|asteroid|sun
elpis|Elpis|asteroid|sun
erato|Erato|asteroid|sun
ausonia|Ausonia|asteroid|sun
cybele|Cybele|asteroid|sun
leto|Leto|asteroid|sun
hesperia|Hesperia|asteroid|sun
panopaea|Panopaea|asteroid|sun
galatea_74|74 Galatea|asteroid|sun
freia|Freia|asteroid|sun
diana|Diana|asteroid|sun
terpsichore|Terpsichore|asteroid|sun
beatrix|Beatrix|asteroid|sun
io_85|85 Io|asteroid|sun
semele|Semele|asteroid|sun
sylvia|Sylvia|asteroid|sun
thisbe|Thisbe|asteroid|sun
julia|Julia|asteroid|sun
antiope|Antiope|asteroid|sun
aegina|Aegina|asteroid|sun
undina|Undina|asteroid|sun
minerva|Minerva|asteroid|sun
aurora|Aurora|asteroid|sun
arethusa|Arethusa|asteroid|sun
aegle|Aegle|asteroid|sun
klotho|Klotho|asteroid|sun
ianthe|Ianthe|asteroid|sun
klymene|Klymene|asteroid|sun
dione_106|106 Dione|asteroid|sun
camilla|Camilla|asteroid|sun
ate|Ate|asteroid|sun
lomia|Lomia|asteroid|sun
lachesis|Lachesis|asteroid|sun
hermione|Hermione|asteroid|sun
johanna|Johanna|asteroid|sun
nemesis|Nemesis|asteroid|sun
antigone|Antigone|asteroid|sun
elektra|Elektra|asteroid|sun
sophrosyne|Sophrosyne|asteroid|sun
meliboea|Meliboea|asteroid|sun
juewa|Juewa|asteroid|sun
siwa|Siwa|asteroid|sun
lumen|Lumen|asteroid|sun
vibilia|Vibilia|asteroid|sun
adeona|Adeona|asteroid|sun
lucina|Lucina|asteroid|sun
protogeneia|Protogeneia|asteroid|sun
nuwa|Nuwa|asteroid|sun
hilda|Hilda|asteroid|sun
bertha|Bertha|asteroid|sun
xanthippe|Xanthippe|asteroid|sun
aemilia|Aemilia|asteroid|sun
eva|Eva|asteroid|sun
loreley|Loreley|asteroid|sun
sibylla|Sibylla|asteroid|sun
ophelia_171|171 Ophelia|asteroid|sun
ino|Ino|asteroid|sun
iduna|Iduna|asteroid|sun
eucharis|Eucharis|asteroid|sun
eunike|Eunike|asteroid|sun
lamberta|Lamberta|asteroid|sun
ismene|Ismene|asteroid|sun
prokne|Prokne|asteroid|sun
philomela|Philomela|asteroid|sun
dynamene|Dynamene|asteroid|sun
pompeja|Pompeja|asteroid|sun
hersilia|Hersilia|asteroid|sun
dido|Dido|asteroid|sun
isolda|Isolda|asteroid|sun
medea|Medea|asteroid|sun
kleopatra|Kleopatra|asteroid|sun
philosophia|Philosophia|asteroid|sun
adelinda|Adelinda|asteroid|sun
athamantis|Athamantis|asteroid|sun
hypatia|Hypatia|asteroid|sun
germania|Germania|asteroid|sun
eukrate|Eukrate|asteroid|sun
bettina|Bettina|asteroid|sun
aletheia|Aletheia|asteroid|sun
huberta|Huberta|asteroid|sun
aline|Aline|asteroid|sun
adorea|Adorea|asteroid|sun
sapientia|Sapientia|asteroid|sun
adelheid|Adelheid|asteroid|sun
thule|Thule|asteroid|sun
emma|Emma|asteroid|sun
josephina|Josephina|asteroid|sun
polyxo|Polyxo|asteroid|sun
bamberga|Bamberga|asteroid|sun
gudrun|Gudrun|asteroid|sun
chicago|Chicago|asteroid|sun
desiderata|Desiderata|asteroid|sun
dembowska|Dembowska|asteroid|sun
ornamenta|Ornamenta|asteroid|sun
eleonora|Eleonora|asteroid|sun
liguria|Liguria|asteroid|sun
ninina|Ninina|asteroid|sun
carlova|Carlova|asteroid|sun
bononia|Bononia|asteroid|sun
palma|Palma|asteroid|sun
ursula|Ursula|asteroid|sun
myrrha|Myrrha|asteroid|sun
siegena|Siegena|asteroid|sun
aquitania|Aquitania|asteroid|sun
charybdis|Charybdis|asteroid|sun
lampetia|Lampetia|asteroid|sun
thia|Thia|asteroid|sun
aspasia|Aspasia|asteroid|sun
chloris|Chloris|asteroid|sun
aurelia|Aurelia|asteroid|sun
bertholda|Bertholda|asteroid|sun
diotima|Diotima|asteroid|sun
gratia|Gratia|asteroid|sun
hippo|Hippo|asteroid|sun
nephele|Nephele|asteroid|sun
eros|Eros|asteroid|sun
gyptis|Gyptis|asteroid|sun
patientia|Patientia|asteroid|sun
argentina|Argentina|asteroid|sun
papagena|Papagena|asteroid|sun
hedwig|Hedwig|asteroid|sun
emita|Emita|asteroid|sun
kreusa|Kreusa|asteroid|sun
comacina|Comacina|asteroid|sun
veritas|Veritas|asteroid|sun
virtus|Virtus|asteroid|sun
cava|Cava|asteroid|sun
marion|Marion|asteroid|sun
princetonia|Princetonia|asteroid|sun
davida|Davida|asteroid|sun
armida|Armida|asteroid|sun
edith|Edith|asteroid|sun
brixia|Brixia|asteroid|sun
helga|Helga|asteroid|sun
herculina|Herculina|asteroid|sun
merapi|Merapi|asteroid|sun
messalina|Messalina|asteroid|sun
stereoskopia|Stereoskopia|asteroid|sun
scheila|Scheila|asteroid|sun
marianna|Marianna|asteroid|sun
elfriede|Elfriede|asteroid|sun
zelinda|Zelinda|asteroid|sun
gerlinde|Gerlinde|asteroid|sun
wratislavia|Wratislavia|asteroid|sun
ekard|Ekard|asteroid|sun
alauda|Alauda|asteroid|sun
interamnia|Interamnia|asteroid|sun
erminia|Erminia|asteroid|sun
boliviana|Boliviana|asteroid|sun
mandeville|Mandeville|asteroid|sun
winchester|Winchester|asteroid|sun
simeisa|Simeisa|asteroid|sun
faina|Faina|asteroid|sun
pulcova|Pulcova|asteroid|sun
tanete|Tanete|asteroid|sun
berbericia|Berbericia|asteroid|sun
armenia|Armenia|asteroid|sun
bredichina|Bredichina|asteroid|sun
hohensteina|Hohensteina|asteroid|sun
pretoria|Pretoria|asteroid|sun
ani|Ani|asteroid|sun
hispania|Hispania|asteroid|sun
tauris|Tauris|asteroid|sun
helio|Helio|asteroid|sun
ulla|Ulla|asteroid|sun
flammario|Flammario|asteroid|sun
freda|Freda|asteroid|sun
rollandia|Rollandia|asteroid|sun
itokawa|Itokawa|asteroid|sun
didymos|Didymos|asteroid|sun
apophis|Apophis|asteroid|sun
bennu|Bennu|asteroid|sun
ryugu|Ryugu|asteroid|sun
churyumov_gerasimenko|67P/Churyumov–Gerasimenko|asteroid|sun
wirtanen|46P/Wirtanen|asteroid|sun
wild_2|81P/Wild 2|asteroid|sun
"""
}
