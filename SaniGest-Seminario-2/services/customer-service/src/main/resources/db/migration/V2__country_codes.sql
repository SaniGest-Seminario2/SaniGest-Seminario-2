-- The country of a customer was stored with its name in Spanish: it becomes its ISO 3166-1 alpha-2 code, and each reader
-- sees its name in their language. A country that is not recognized stops the migration: it has to be corrected first.
CREATE TEMPORARY TABLE country_names (code VARCHAR(2) NOT NULL, name TEXT PRIMARY KEY) ON COMMIT DROP;
INSERT INTO country_names (code, name) VALUES
    ('AD', 'andorra'), ('AE', 'emiratos árabes unidos'), ('AE', 'united arab emirates'), ('AF', 'afganistán'),
    ('AF', 'afghanistan'), ('AG', 'antigua y barbuda'), ('AG', 'antigua & barbuda'), ('AI', 'anguila'),
    ('AI', 'anguilla'), ('AL', 'albania'), ('AM', 'armenia'), ('AO', 'angola'), ('AR', 'argentina'),
    ('AS', 'samoa americana'), ('AS', 'american samoa'), ('AT', 'austria'), ('AU', 'australia'), ('AW', 'aruba'),
    ('AX', 'islas aland'), ('AX', 'åland islands'), ('AZ', 'azerbaiyán'), ('AZ', 'azerbaijan'),
    ('BA', 'bosnia y herzegovina'), ('BA', 'bosnia & herzegovina'), ('BB', 'barbados'), ('BD', 'bangladés'),
    ('BD', 'bangladesh'), ('BE', 'bélgica'), ('BE', 'belgium'), ('BF', 'burkina faso'), ('BG', 'bulgaria'),
    ('BH', 'baréin'), ('BH', 'bahrain'), ('BI', 'burundi'), ('BJ', 'benín'), ('BJ', 'benin'), ('BL', 'san bartolomé'),
    ('BL', 'st. barthélemy'), ('BM', 'bermudas'), ('BM', 'bermuda'), ('BN', 'brunéi'), ('BN', 'brunei'),
    ('BO', 'bolivia'), ('BQ', 'caribe neerlandés'), ('BQ', 'caribbean netherlands'), ('BR', 'brasil'),
    ('BR', 'brazil'), ('BS', 'bahamas'), ('BT', 'bután'), ('BT', 'bhutan'), ('BW', 'botsuana'), ('BW', 'botswana'),
    ('BY', 'bielorrusia'), ('BY', 'belarus'), ('BZ', 'belice'), ('BZ', 'belize'), ('CA', 'canadá'), ('CA', 'canada'),
    ('CC', 'islas cocos'), ('CC', 'cocos (keeling) islands'), ('CD', 'república democrática del congo'),
    ('CD', 'congo - kinshasa'), ('CF', 'república centroafricana'), ('CF', 'central african republic'),
    ('CG', 'congo'), ('CG', 'congo - brazzaville'), ('CH', 'suiza'), ('CH', 'switzerland'), ('CI', 'côte d’ivoire'),
    ('CK', 'islas cook'), ('CK', 'cook islands'), ('CL', 'chile'), ('CM', 'camerún'), ('CM', 'cameroon'),
    ('CN', 'china'), ('CO', 'colombia'), ('CR', 'costa rica'), ('CU', 'cuba'), ('CV', 'cabo verde'),
    ('CV', 'cape verde'), ('CW', 'curazao'), ('CW', 'curaçao'), ('CX', 'isla de navidad'), ('CX', 'christmas island'),
    ('CY', 'chipre'), ('CY', 'cyprus'), ('CZ', 'chequia'), ('CZ', 'czechia'), ('DE', 'alemania'), ('DE', 'germany'),
    ('DJ', 'yibuti'), ('DJ', 'djibouti'), ('DK', 'dinamarca'), ('DK', 'denmark'), ('DM', 'dominica'),
    ('DO', 'república dominicana'), ('DO', 'dominican republic'), ('DZ', 'argelia'), ('DZ', 'algeria'),
    ('EC', 'ecuador'), ('EE', 'estonia'), ('EG', 'egipto'), ('EG', 'egypt'), ('EH', 'sáhara occidental'),
    ('EH', 'western sahara'), ('ER', 'eritrea'), ('ES', 'españa'), ('ES', 'spain'), ('ET', 'etiopía'),
    ('ET', 'ethiopia'), ('FI', 'finlandia'), ('FI', 'finland'), ('FJ', 'fiyi'), ('FJ', 'fiji'),
    ('FK', 'islas malvinas'), ('FK', 'falkland islands'), ('FM', 'micronesia'), ('FO', 'islas feroe'),
    ('FO', 'faroe islands'), ('FR', 'francia'), ('FR', 'france'), ('GA', 'gabón'), ('GA', 'gabon'),
    ('GB', 'reino unido'), ('GB', 'united kingdom'), ('GD', 'granada'), ('GD', 'grenada'), ('GE', 'georgia'),
    ('GF', 'guayana francesa'), ('GF', 'french guiana'), ('GG', 'guernesey'), ('GG', 'guernsey'), ('GH', 'ghana'),
    ('GI', 'gibraltar'), ('GL', 'groenlandia'), ('GL', 'greenland'), ('GM', 'gambia'), ('GN', 'guinea'),
    ('GP', 'guadalupe'), ('GP', 'guadeloupe'), ('GQ', 'guinea ecuatorial'), ('GQ', 'equatorial guinea'),
    ('GR', 'grecia'), ('GR', 'greece'), ('GT', 'guatemala'), ('GU', 'guam'), ('GW', 'guinea-bisáu'),
    ('GW', 'guinea-bissau'), ('GY', 'guyana'), ('HK', 'rae de hong kong (china)'), ('HK', 'hong kong sar china'),
    ('HN', 'honduras'), ('HR', 'croacia'), ('HR', 'croatia'), ('HT', 'haití'), ('HT', 'haiti'), ('HU', 'hungría'),
    ('HU', 'hungary'), ('ID', 'indonesia'), ('IE', 'irlanda'), ('IE', 'ireland'), ('IL', 'israel'),
    ('IM', 'isla de man'), ('IM', 'isle of man'), ('IN', 'india'), ('IQ', 'irak'), ('IQ', 'iraq'), ('IR', 'irán'),
    ('IR', 'iran'), ('IS', 'islandia'), ('IS', 'iceland'), ('IT', 'italia'), ('IT', 'italy'), ('JE', 'jersey'),
    ('JM', 'jamaica'), ('JO', 'jordania'), ('JO', 'jordan'), ('JP', 'japón'), ('JP', 'japan'), ('KE', 'kenia'),
    ('KE', 'kenya'), ('KG', 'kirguistán'), ('KG', 'kyrgyzstan'), ('KH', 'camboya'), ('KH', 'cambodia'),
    ('KI', 'kiribati'), ('KM', 'comoras'), ('KM', 'comoros'), ('KN', 'san cristóbal y nieves'),
    ('KN', 'st. kitts & nevis'), ('KP', 'corea del norte'), ('KP', 'north korea'), ('KR', 'corea del sur'),
    ('KR', 'south korea'), ('KW', 'kuwait'), ('KY', 'islas caimán'), ('KY', 'cayman islands'), ('KZ', 'kazajistán'),
    ('KZ', 'kazakhstan'), ('LA', 'laos'), ('LB', 'líbano'), ('LB', 'lebanon'), ('LC', 'santa lucía'),
    ('LC', 'st. lucia'), ('LI', 'liechtenstein'), ('LK', 'sri lanka'), ('LR', 'liberia'), ('LS', 'lesoto'),
    ('LS', 'lesotho'), ('LT', 'lituania'), ('LT', 'lithuania'), ('LU', 'luxemburgo'), ('LU', 'luxembourg'),
    ('LV', 'letonia'), ('LV', 'latvia'), ('LY', 'libia'), ('LY', 'libya'), ('MA', 'marruecos'), ('MA', 'morocco'),
    ('MC', 'mónaco'), ('MC', 'monaco'), ('MD', 'moldavia'), ('MD', 'moldova'), ('ME', 'montenegro'),
    ('MF', 'san martín'), ('MF', 'st. martin'), ('MG', 'madagascar'), ('MH', 'islas marshall'),
    ('MH', 'marshall islands'), ('MK', 'macedonia del norte'), ('MK', 'north macedonia'), ('ML', 'mali'),
    ('MM', 'myanmar (birmania)'), ('MM', 'myanmar (burma)'), ('MN', 'mongolia'), ('MO', 'rae de macao (china)'),
    ('MO', 'macao sar china'), ('MP', 'islas marianas del norte'), ('MP', 'northern mariana islands'),
    ('MQ', 'martinica'), ('MQ', 'martinique'), ('MR', 'mauritania'), ('MS', 'montserrat'), ('MT', 'malta'),
    ('MU', 'mauricio'), ('MU', 'mauritius'), ('MV', 'maldivas'), ('MV', 'maldives'), ('MW', 'malaui'),
    ('MW', 'malawi'), ('MX', 'méxico'), ('MX', 'mexico'), ('MY', 'malasia'), ('MY', 'malaysia'), ('MZ', 'mozambique'),
    ('NA', 'namibia'), ('NC', 'nueva caledonia'), ('NC', 'new caledonia'), ('NE', 'níger'), ('NE', 'niger'),
    ('NF', 'isla norfolk'), ('NF', 'norfolk island'), ('NG', 'nigeria'), ('NI', 'nicaragua'), ('NL', 'países bajos'),
    ('NL', 'netherlands'), ('NO', 'noruega'), ('NO', 'norway'), ('NP', 'nepal'), ('NR', 'nauru'), ('NU', 'niue'),
    ('NZ', 'nueva zelanda'), ('NZ', 'new zealand'), ('OM', 'omán'), ('OM', 'oman'), ('PA', 'panamá'),
    ('PA', 'panama'), ('PE', 'perú'), ('PE', 'peru'), ('PF', 'polinesia francesa'), ('PF', 'french polynesia'),
    ('PG', 'papúa nueva guinea'), ('PG', 'papua new guinea'), ('PH', 'filipinas'), ('PH', 'philippines'),
    ('PK', 'pakistán'), ('PK', 'pakistan'), ('PL', 'polonia'), ('PL', 'poland'), ('PM', 'san pedro y miquelón'),
    ('PM', 'st. pierre & miquelon'), ('PN', 'islas pitcairn'), ('PN', 'pitcairn islands'), ('PR', 'puerto rico'),
    ('PS', 'territorios palestinos'), ('PS', 'palestinian territories'), ('PT', 'portugal'), ('PW', 'palaos'),
    ('PW', 'palau'), ('PY', 'paraguay'), ('QA', 'catar'), ('QA', 'qatar'), ('RE', 'reunión'), ('RE', 'réunion'),
    ('RO', 'rumanía'), ('RO', 'romania'), ('RS', 'serbia'), ('RU', 'rusia'), ('RU', 'russia'), ('RW', 'ruanda'),
    ('RW', 'rwanda'), ('SA', 'arabia saudí'), ('SA', 'saudi arabia'), ('SB', 'islas salomón'),
    ('SB', 'solomon islands'), ('SC', 'seychelles'), ('SD', 'sudán'), ('SD', 'sudan'), ('SE', 'suecia'),
    ('SE', 'sweden'), ('SG', 'singapur'), ('SG', 'singapore'), ('SH', 'santa elena'), ('SH', 'st. helena'),
    ('SI', 'eslovenia'), ('SI', 'slovenia'), ('SK', 'eslovaquia'), ('SK', 'slovakia'), ('SL', 'sierra leona'),
    ('SL', 'sierra leone'), ('SM', 'san marino'), ('SN', 'senegal'), ('SO', 'somalia'), ('SR', 'surinam'),
    ('SR', 'suriname'), ('SS', 'sudán del sur'), ('SS', 'south sudan'), ('ST', 'santo tomé y príncipe'),
    ('ST', 'são tomé & príncipe'), ('SV', 'el salvador'), ('SX', 'sint maarten'), ('SY', 'siria'), ('SY', 'syria'),
    ('SZ', 'esuatini'), ('SZ', 'eswatini'), ('TC', 'islas turcas y caicos'), ('TC', 'turks & caicos islands'),
    ('TD', 'chad'), ('TG', 'togo'), ('TH', 'tailandia'), ('TH', 'thailand'), ('TJ', 'tayikistán'),
    ('TJ', 'tajikistan'), ('TK', 'tokelau'), ('TL', 'timor-leste'), ('TM', 'turkmenistán'), ('TM', 'turkmenistan'),
    ('TN', 'túnez'), ('TN', 'tunisia'), ('TO', 'tonga'), ('TR', 'turquía'), ('TR', 'türkiye'),
    ('TT', 'trinidad y tobago'), ('TT', 'trinidad & tobago'), ('TV', 'tuvalu'), ('TW', 'taiwán'), ('TW', 'taiwan'),
    ('TZ', 'tanzania'), ('UA', 'ucrania'), ('UA', 'ukraine'), ('UG', 'uganda'), ('US', 'estados unidos'),
    ('US', 'united states'), ('UY', 'uruguay'), ('UZ', 'uzbekistán'), ('UZ', 'uzbekistan'),
    ('VA', 'ciudad del vaticano'), ('VA', 'vatican city'), ('VC', 'san vicente y las granadinas'),
    ('VC', 'st. vincent & grenadines'), ('VE', 'venezuela'), ('VG', 'islas vírgenes británicas'),
    ('VG', 'british virgin islands'), ('VI', 'islas vírgenes de ee. uu.'), ('VI', 'u.s. virgin islands'),
    ('VN', 'vietnam'), ('VU', 'vanuatu'), ('WF', 'wallis y futuna'), ('WF', 'wallis & futuna'), ('WS', 'samoa'),
    ('YE', 'yemen'), ('YT', 'mayotte'), ('ZA', 'sudáfrica'), ('ZA', 'south africa'), ('ZM', 'zambia'),
    ('ZW', 'zimbabue'), ('ZW', 'zimbabwe'), ('TR', 'turkey'), ('MK', 'macedonia'), ('SZ', 'suazilandia');

DO $$
DECLARE unknown TEXT;
BEGIN
    SELECT string_agg(DISTINCT country, '; ') INTO unknown FROM customers
    WHERE lower(btrim(country)) NOT IN (SELECT name FROM country_names);
    IF unknown IS NOT NULL THEN
        RAISE EXCEPTION 'Unknown countries in customers: %', unknown;
    END IF;
END $$;

UPDATE customers SET country = c.code FROM country_names c WHERE c.name = lower(btrim(customers.country));

ALTER TABLE customers ALTER COLUMN country TYPE VARCHAR(2);
ALTER TABLE customers ADD CONSTRAINT ck_customers_country_code CHECK (country ~ '^[A-Z]{2}$');
