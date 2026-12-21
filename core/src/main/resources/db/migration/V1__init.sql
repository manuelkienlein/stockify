-- Stockify Core – initial schema and reference data.

-- -----------------------------------------------------------------------------
-- Currencies and catalog reference data
-- -----------------------------------------------------------------------------

CREATE TABLE currency (
    code varchar(3) NOT NULL UNIQUE,
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name text NOT NULL,
    symbol text
);

INSERT INTO currency(code,name,symbol) VALUES
    ('AED', 'VAE-Dirham', 'AED'),
    ('AFN', 'Afghanischer Afghani', '؋'),
    ('ALL', 'Albanischer Lek', 'ALL'),
    ('AMD', 'Armenischer Dram', '֏'),
    ('ANG', 'Niederländische-Antillen-Gulden', 'ANG'),
    ('AOA', 'Angolanischer Kwanza', 'Kz'),
    ('ARS', 'Argentinischer Peso', '$'),
    ('AUD', 'Australischer Dollar', '$'),
    ('AWG', 'Aruba-Florin', 'AWG'),
    ('AZN', 'Aserbaidschan-Manat', '₼'),
    ('BAM', 'Konvertible Mark Bosnien und Herzegowina', 'KM'),
    ('BBD', 'Barbados-Dollar', '$'),
    ('BDT', 'Bangladesch-Taka', '৳'),
    ('BGN', 'Bulgarischer Lew', 'BGN'),
    ('BHD', 'Bahrain-Dinar', 'BHD'),
    ('BIF', 'Burundi-Franc', 'BIF'),
    ('BMD', 'Bermuda-Dollar', '$'),
    ('BND', 'Brunei-Dollar', '$'),
    ('BOB', 'Bolivianischer Boliviano', 'Bs'),
    ('BRL', 'Brasilianischer Real', 'R$'),
    ('BSD', 'Bahamas-Dollar', '$'),
    ('BTN', 'Bhutan-Ngultrum', 'BTN'),
    ('BWP', 'Botswanischer Pula', 'P'),
    ('BYN', 'Weißrussischer Rubel', 'р.'),
    ('BZD', 'Belize-Dollar', '$'),
    ('CAD', 'Kanadischer Dollar', '$'),
    ('CDF', 'Kongo-Franc', 'CDF'),
    ('CHF', 'Schweizer Franken', 'CHF'),
    ('CLP', 'Chilenischer Peso', '$'),
    ('CNY', 'Renminbi Yuan', '¥'),
    ('COP', 'Kolumbianischer Peso', '$'),
    ('CRC', 'Costa-Rica-Colón', '₡'),
    ('CUC', 'Kubanischer Peso (konvertibel)', 'Cub$'),
    ('CUP', 'Kubanischer Peso', '$'),
    ('CVE', 'Cabo-Verde-Escudo', 'CVE'),
    ('CZK', 'Tschechische Krone', 'Kč'),
    ('DJF', 'Dschibuti-Franc', 'DJF'),
    ('DKK', 'Dänische Krone', 'kr'),
    ('DOP', 'Dominikanischer Peso', '$'),
    ('DZD', 'Algerischer Dinar', 'DZD'),
    ('EGP', 'Ägyptisches Pfund', 'E£'),
    ('ERN', 'Eritreischer Nakfa', 'ERN'),
    ('ETB', 'Äthiopischer Birr', 'ETB'),
    ('EUR', 'Euro', '€'),
    ('FJD', 'Fidschi-Dollar', '$'),
    ('FKP', 'Falkland-Pfund', 'Fl£'),
    ('GBP', 'Britisches Pfund', '£'),
    ('GEL', 'Georgischer Lari', '₾'),
    ('GHS', 'Ghanaischer Cedi', '₵'),
    ('GIP', 'Gibraltar-Pfund', '£'),
    ('GMD', 'Gambia-Dalasi', 'GMD'),
    ('GNF', 'Guinea-Franc', 'F.G.'),
    ('GTQ', 'Guatemaltekischer Quetzal', 'Q'),
    ('GYD', 'Guyana-Dollar', '$'),
    ('HKD', 'Hongkong-Dollar', '$'),
    ('HNL', 'Honduras-Lempira', 'L'),
    ('HRK', 'Kroatischer Kuna', 'kn'),
    ('HTG', 'Haitianische Gourde', 'HTG'),
    ('HUF', 'Ungarischer Forint', 'Ft'),
    ('IDR', 'Indonesische Rupiah', 'Rp'),
    ('ILS', 'Israelischer Neuer Schekel', '₪'),
    ('INR', 'Indische Rupie', '₹'),
    ('IQD', 'Irakischer Dinar', 'IQD'),
    ('IRR', 'Iranischer Rial', 'IRR'),
    ('ISK', 'Isländische Krone', 'kr'),
    ('JMD', 'Jamaika-Dollar', '$'),
    ('JOD', 'Jordanischer Dinar', 'JOD'),
    ('JPY', 'Japanischer Yen', '¥'),
    ('KES', 'Kenia-Schilling', 'KES'),
    ('KGS', 'Kirgisischer Som', '⃀'),
    ('KHR', 'Kambodschanischer Riel', '៛'),
    ('KMF', 'Komoren-Franc', 'FC'),
    ('KPW', 'Nordkoreanischer Won', '₩'),
    ('KRW', 'Südkoreanischer Won', '₩'),
    ('KWD', 'Kuwait-Dinar', 'KWD'),
    ('KYD', 'Kaiman-Dollar', '$'),
    ('KZT', 'Kasachischer Tenge', '₸'),
    ('LAK', 'Laotischer Kip', '₭'),
    ('LBP', 'Libanesisches Pfund', 'L£'),
    ('LKR', 'Sri-Lanka-Rupie', 'Rs'),
    ('LRD', 'Liberianischer Dollar', '$'),
    ('LSL', 'Loti', 'LSL'),
    ('LYD', 'Libyscher Dinar', 'LYD'),
    ('MAD', 'Marokkanischer Dirham', 'MAD'),
    ('MDL', 'Moldau-Leu', 'MDL'),
    ('MGA', 'Madagaskar-Ariary', 'Ar'),
    ('MKD', 'Mazedonischer Denar', 'MKD'),
    ('MMK', 'Myanmarischer Kyat', 'K'),
    ('MNT', 'Mongolischer Tögrög', '₮'),
    ('MOP', 'Macao-Pataca', 'MOP'),
    ('MRU', 'Mauretanischer Ouguiya', 'MRU'),
    ('MUR', 'Mauritius-Rupie', 'Rs'),
    ('MVR', 'Malediven-Rufiyaa', 'MVR'),
    ('MWK', 'Malawi-Kwacha', 'MWK'),
    ('MXN', 'Mexikanischer Peso', '$'),
    ('MYR', 'Malaysischer Ringgit', 'RM'),
    ('MZN', 'Mosambikanischer Metical', 'MZN'),
    ('NAD', 'Namibia-Dollar', '$'),
    ('NGN', 'Nigerianischer Naira', '₦'),
    ('NIO', 'Nicaragua-Córdoba', 'C$'),
    ('NOK', 'Norwegische Krone', 'kr'),
    ('NPR', 'Nepalesische Rupie', 'Rs'),
    ('NZD', 'Neuseeland-Dollar', '$'),
    ('OMR', 'Omanischer Rial', 'OMR'),
    ('PAB', 'Panamaischer Balboa', 'PAB'),
    ('PEN', 'Peruanischer Sol', 'PEN'),
    ('PGK', 'Papua-neuguineischer Kina', 'PGK'),
    ('PHP', 'Philippinischer Peso', '₱'),
    ('PKR', 'Pakistanische Rupie', 'Rs'),
    ('PLN', 'Polnischer Złoty', 'zł'),
    ('PYG', 'Paraguayischer Guaraní', '₲'),
    ('QAR', 'Katar-Riyal', 'QAR'),
    ('RON', 'Rumänischer Leu', 'L'),
    ('RSD', 'Serbischer Dinar', 'RSD'),
    ('RUB', 'Russischer Rubel', '₽'),
    ('RWF', 'Ruanda-Franc', 'F.Rw'),
    ('SAR', 'Saudi-Rial', 'SAR'),
    ('SBD', 'Salomonen-Dollar', '$'),
    ('SCR', 'Seychellen-Rupie', 'SCR'),
    ('SDG', 'Sudanesisches Pfund', 'SDG'),
    ('SEK', 'Schwedische Krone', 'kr'),
    ('SGD', 'Singapur-Dollar', '$'),
    ('SHP', 'St.-Helena-Pfund', '£'),
    ('SLE', 'Sierra-leonischer Leone', 'SLE'),
    ('SLL', 'Sierra-leonischer Leone (1964–2022)', 'SLL'),
    ('SOS', 'Somalia-Schilling', 'SOS'),
    ('SRD', 'Suriname-Dollar', '$'),
    ('SSP', 'Südsudanesisches Pfund', '£'),
    ('STN', 'São-toméischer Dobra', 'Db'),
    ('SVC', 'El Salvador Colon', 'SVC'),
    ('SYP', 'Syrisches Pfund', 'SYP'),
    ('SZL', 'Swasiländischer Lilangeni', 'SZL'),
    ('THB', 'Thailändischer Baht', '฿'),
    ('TJS', 'Tadschikistan-Somoni', 'TJS'),
    ('TMT', 'Turkmenistan-Manat', 'TMT'),
    ('TND', 'Tunesischer Dinar', 'TND'),
    ('TOP', 'Tongaischer Paʻanga', 'T$'),
    ('TRY', 'Türkische Lira', '₺'),
    ('TTD', 'Trinidad-und-Tobago-Dollar', '$'),
    ('TWD', 'Neuer Taiwan-Dollar', 'NT$'),
    ('TZS', 'Tansania-Schilling', 'TZS'),
    ('UAH', 'Ukrainische Hrywnja', '₴'),
    ('UGX', 'Uganda-Schilling', 'UGX'),
    ('USD', 'US-Dollar', '$'),
    ('UYU', 'Uruguayischer Peso', '$'),
    ('UZS', 'Usbekistan-Sum', 'UZS'),
    ('VES', 'Venezolanischer Bolívar', 'VES'),
    ('VND', 'Vietnamesischer Dong', '₫'),
    ('VUV', 'Vanuatu-Vatu', 'VUV'),
    ('WST', 'Samoanischer Tala', 'WST'),
    ('XAF', 'CFA-Franc (BEAC)', 'FCFA'),
    ('XCD', 'Ostkaribischer Dollar', '$'),
    ('XCG', 'Karibischer Gulden', 'Cg.'),
    ('XDR', 'Sonderziehungsrechte', 'XDR'),
    ('XOF', 'CFA-Franc (BCEAO)', 'F CFA'),
    ('XPF', 'CFP-Franc', 'CFPF'),
    ('XSU', 'SUCRE', 'XSU'),
    ('YER', 'Jemen-Rial', 'YER'),
    ('ZAR', 'Südafrikanischer Rand', 'R'),
    ('ZMW', 'Kwacha', 'K'),
    ('ZWG', 'Simbabwe-Gold', 'ZWG'),
    ('ZWL', 'Simbabwe-Dollar (2009)', 'ZWL'),
    ('XAU', 'Unze Gold', 'XAU'),
    ('XAG', 'Unze Silber', 'XAG'),
    ('DEM', 'Deutsche Mark', 'DM'),
    ('GBX', 'Britischer Penny', 'p');

CREATE TABLE country (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code varchar(2) UNIQUE CHECK (code ~ '^[A-Z]{2}$'),
    name varchar(80) NOT NULL UNIQUE
);

CREATE TABLE sector (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code varchar(100) NOT NULL UNIQUE,
    name varchar(100) NOT NULL UNIQUE
);

CREATE TABLE industry (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code varchar(100) NOT NULL UNIQUE,
    name varchar(100) NOT NULL UNIQUE,
    sector_id bigint REFERENCES sector(id)
);

INSERT INTO country(code,name) VALUES
    ('AD', 'Andorra'),
    ('AE', 'Vereinigte Arabische Emirate'),
    ('AF', 'Afghanistan'),
    ('AG', 'Antigua und Barbuda'),
    ('AI', 'Anguilla'),
    ('AL', 'Albanien'),
    ('AM', 'Armenien'),
    ('AO', 'Angola'),
    ('AQ', 'Antarktis'),
    ('AR', 'Argentinien'),
    ('AS', 'Amerikanisch-Samoa'),
    ('AT', 'Österreich'),
    ('AU', 'Australien'),
    ('AW', 'Aruba'),
    ('AX', 'Ålandinseln'),
    ('AZ', 'Aserbaidschan'),
    ('BA', 'Bosnien und Herzegowina'),
    ('BB', 'Barbados'),
    ('BD', 'Bangladesch'),
    ('BE', 'Belgien'),
    ('BF', 'Burkina Faso'),
    ('BG', 'Bulgarien'),
    ('BH', 'Bahrain'),
    ('BI', 'Burundi'),
    ('BJ', 'Benin'),
    ('BL', 'St. Barthélemy'),
    ('BM', 'Bermuda'),
    ('BN', 'Brunei Darussalam'),
    ('BO', 'Bolivien'),
    ('BQ', 'Karibische Niederlande'),
    ('BR', 'Brasilien'),
    ('BS', 'Bahamas'),
    ('BT', 'Bhutan'),
    ('BV', 'Bouvetinsel'),
    ('BW', 'Botsuana'),
    ('BY', 'Belarus'),
    ('BZ', 'Belize'),
    ('CA', 'Kanada'),
    ('CC', 'Kokosinseln'),
    ('CD', 'Kongo-Kinshasa'),
    ('CF', 'Zentralafrikanische Republik'),
    ('CG', 'Kongo-Brazzaville'),
    ('CH', 'Schweiz'),
    ('CI', 'Côte d’Ivoire'),
    ('CK', 'Cookinseln'),
    ('CL', 'Chile'),
    ('CM', 'Kamerun'),
    ('CN', 'China'),
    ('CO', 'Kolumbien'),
    ('CR', 'Costa Rica'),
    ('CU', 'Kuba'),
    ('CV', 'Cabo Verde'),
    ('CW', 'Curaçao'),
    ('CX', 'Weihnachtsinsel'),
    ('CY', 'Zypern'),
    ('CZ', 'Tschechien'),
    ('DE', 'Deutschland'),
    ('DJ', 'Dschibuti'),
    ('DK', 'Dänemark'),
    ('DM', 'Dominica'),
    ('DO', 'Dominikanische Republik'),
    ('DZ', 'Algerien'),
    ('EC', 'Ecuador'),
    ('EE', 'Estland'),
    ('EG', 'Ägypten'),
    ('EH', 'Westsahara'),
    ('ER', 'Eritrea'),
    ('ES', 'Spanien'),
    ('ET', 'Äthiopien'),
    ('FI', 'Finnland'),
    ('FJ', 'Fidschi'),
    ('FK', 'Falklandinseln'),
    ('FM', 'Mikronesien'),
    ('FO', 'Färöer'),
    ('FR', 'Frankreich'),
    ('GA', 'Gabun'),
    ('GB', 'Vereinigtes Königreich'),
    ('GD', 'Grenada'),
    ('GE', 'Georgien'),
    ('GF', 'Französisch-Guayana'),
    ('GG', 'Guernsey'),
    ('GH', 'Ghana'),
    ('GI', 'Gibraltar'),
    ('GL', 'Grönland'),
    ('GM', 'Gambia'),
    ('GN', 'Guinea'),
    ('GP', 'Guadeloupe'),
    ('GQ', 'Äquatorialguinea'),
    ('GR', 'Griechenland'),
    ('GS', 'Südgeorgien und die Südlichen Sandwichinseln'),
    ('GT', 'Guatemala'),
    ('GU', 'Guam'),
    ('GW', 'Guinea-Bissau'),
    ('GY', 'Guyana'),
    ('HK', 'Sonderverwaltungsregion Hongkong'),
    ('HM', 'Heard und McDonaldinseln'),
    ('HN', 'Honduras'),
    ('HR', 'Kroatien'),
    ('HT', 'Haiti'),
    ('HU', 'Ungarn'),
    ('ID', 'Indonesien'),
    ('IE', 'Irland'),
    ('IL', 'Israel'),
    ('IM', 'Isle of Man'),
    ('IN', 'Indien'),
    ('IO', 'Britisches Territorium im Indischen Ozean'),
    ('IQ', 'Irak'),
    ('IR', 'Iran'),
    ('IS', 'Island'),
    ('IT', 'Italien'),
    ('JE', 'Jersey'),
    ('JM', 'Jamaika'),
    ('JO', 'Jordanien'),
    ('JP', 'Japan'),
    ('KE', 'Kenia'),
    ('KG', 'Kirgisistan'),
    ('KH', 'Kambodscha'),
    ('KI', 'Kiribati'),
    ('KM', 'Komoren'),
    ('KN', 'St. Kitts und Nevis'),
    ('KP', 'Nordkorea'),
    ('KR', 'Südkorea'),
    ('KW', 'Kuwait'),
    ('KY', 'Kaimaninseln'),
    ('KZ', 'Kasachstan'),
    ('LA', 'Laos'),
    ('LB', 'Libanon'),
    ('LC', 'St. Lucia'),
    ('LI', 'Liechtenstein'),
    ('LK', 'Sri Lanka'),
    ('LR', 'Liberia'),
    ('LS', 'Lesotho'),
    ('LT', 'Litauen'),
    ('LU', 'Luxemburg'),
    ('LV', 'Lettland'),
    ('LY', 'Libyen'),
    ('MA', 'Marokko'),
    ('MC', 'Monaco'),
    ('MD', 'Republik Moldau'),
    ('ME', 'Montenegro'),
    ('MF', 'St. Martin'),
    ('MG', 'Madagaskar'),
    ('MH', 'Marshallinseln'),
    ('MK', 'Nordmazedonien'),
    ('ML', 'Mali'),
    ('MM', 'Myanmar'),
    ('MN', 'Mongolei'),
    ('MO', 'Sonderverwaltungsregion Macau'),
    ('MP', 'Nördliche Marianen'),
    ('MQ', 'Martinique'),
    ('MR', 'Mauretanien'),
    ('MS', 'Montserrat'),
    ('MT', 'Malta'),
    ('MU', 'Mauritius'),
    ('MV', 'Malediven'),
    ('MW', 'Malawi'),
    ('MX', 'Mexiko'),
    ('MY', 'Malaysia'),
    ('MZ', 'Mosambik'),
    ('NA', 'Namibia'),
    ('NC', 'Neukaledonien'),
    ('NE', 'Niger'),
    ('NF', 'Norfolkinsel'),
    ('NG', 'Nigeria'),
    ('NI', 'Nicaragua'),
    ('NL', 'Niederlande'),
    ('NO', 'Norwegen'),
    ('NP', 'Nepal'),
    ('NR', 'Nauru'),
    ('NU', 'Niue'),
    ('NZ', 'Neuseeland'),
    ('OM', 'Oman'),
    ('PA', 'Panama'),
    ('PE', 'Peru'),
    ('PF', 'Französisch-Polynesien'),
    ('PG', 'Papua-Neuguinea'),
    ('PH', 'Philippinen'),
    ('PK', 'Pakistan'),
    ('PL', 'Polen'),
    ('PM', 'St. Pierre und Miquelon'),
    ('PN', 'Pitcairninseln'),
    ('PR', 'Puerto Rico'),
    ('PS', 'Palästinensische Autonomiegebiete'),
    ('PT', 'Portugal'),
    ('PW', 'Palau'),
    ('PY', 'Paraguay'),
    ('QA', 'Katar'),
    ('RE', 'Réunion'),
    ('RO', 'Rumänien'),
    ('RS', 'Serbien'),
    ('RU', 'Russland'),
    ('RW', 'Ruanda'),
    ('SA', 'Saudi-Arabien'),
    ('SB', 'Salomonen'),
    ('SC', 'Seychellen'),
    ('SD', 'Sudan'),
    ('SE', 'Schweden'),
    ('SG', 'Singapur'),
    ('SH', 'St. Helena'),
    ('SI', 'Slowenien'),
    ('SJ', 'Spitzbergen und Jan Mayen'),
    ('SK', 'Slowakei'),
    ('SL', 'Sierra Leone'),
    ('SM', 'San Marino'),
    ('SN', 'Senegal'),
    ('SO', 'Somalia'),
    ('SR', 'Suriname'),
    ('SS', 'Südsudan'),
    ('ST', 'São Tomé und Príncipe'),
    ('SV', 'El Salvador'),
    ('SX', 'Sint Maarten'),
    ('SY', 'Syrien'),
    ('SZ', 'Eswatini'),
    ('TC', 'Turks- und Caicosinseln'),
    ('TD', 'Tschad'),
    ('TF', 'Französische Süd- und Antarktisgebiete'),
    ('TG', 'Togo'),
    ('TH', 'Thailand'),
    ('TJ', 'Tadschikistan'),
    ('TK', 'Tokelau'),
    ('TL', 'Timor-Leste'),
    ('TM', 'Turkmenistan'),
    ('TN', 'Tunesien'),
    ('TO', 'Tonga'),
    ('TR', 'Türkei'),
    ('TT', 'Trinidad und Tobago'),
    ('TV', 'Tuvalu'),
    ('TW', 'Taiwan'),
    ('TZ', 'Tansania'),
    ('UA', 'Ukraine'),
    ('UG', 'Uganda'),
    ('UM', 'Amerikanische Überseeinseln'),
    ('US', 'USA'),
    ('UY', 'Uruguay'),
    ('UZ', 'Usbekistan'),
    ('VA', 'Vatikanstadt'),
    ('VC', 'St. Vincent und die Grenadinen'),
    ('VE', 'Venezuela'),
    ('VG', 'Britische Jungferninseln'),
    ('VI', 'Amerikanische Jungferninseln'),
    ('VN', 'Vietnam'),
    ('VU', 'Vanuatu'),
    ('WF', 'Wallis und Futuna'),
    ('WS', 'Samoa'),
    ('YE', 'Jemen'),
    ('YT', 'Mayotte'),
    ('ZA', 'Südafrika'),
    ('ZM', 'Sambia'),
    ('ZW', 'Simbabwe');

INSERT INTO sector(code,name) VALUES
    ('TECHNOLOGY', 'Technologie'),
    ('ENERGY', 'Energie'),
    ('FINANCIALS', 'Finanzen'),
    ('HEALTH_CARE', 'Gesundheit'),
    ('MATERIALS', 'Grundstoffe'),
    ('REAL_ESTATE', 'Immobilien'),
    ('INDUSTRIALS', 'Industrie'),
    ('COMMUNICATION_SERVICES', 'Kommunikation'),
    ('CONSUMER', 'Konsum'),
    ('UTILITIES', 'Versorger');

-- Only the original ten sectors also serve as broad industry categories.
INSERT INTO industry(code,name,sector_id) SELECT code,name,id FROM sector;
INSERT INTO industry(code,name,sector_id)
SELECT 'SEMICONDUCTORS','Halbleiter',id FROM sector WHERE code='TECHNOLOGY';

INSERT INTO sector(code,name) VALUES
    ('CONSUMER_DISCRETIONARY', 'Zyklischer Konsum'),
    ('CONSUMER_STAPLES', 'Nichtzyklischer Konsum');

-- Market and report imports require a registered currency.
CREATE FUNCTION resolve_currency(value varchar) RETURNS bigint LANGUAGE plpgsql STABLE STRICT AS $$
DECLARE result bigint;
BEGIN
    SELECT id INTO result FROM currency WHERE code=value;
    IF result IS NULL THEN
        RAISE EXCEPTION 'Unknown currency %',value USING ERRCODE='23514';
    END IF;
    RETURN result;
END $$;

CREATE FUNCTION resolve_country(value varchar) RETURNS bigint LANGUAGE plpgsql STABLE STRICT AS $$
DECLARE result bigint;
BEGIN
    IF lower(value) IN ('united states','united states of america','vereinigte staaten','vereinigte staaten von amerika','usa') THEN
        value := 'US';
    END IF;
    SELECT id INTO result FROM country WHERE code=upper(value);
    IF result IS NULL THEN SELECT id INTO result FROM country WHERE name=value; END IF;
    IF result IS NULL THEN
        RAISE EXCEPTION 'Unknown country %',value USING ERRCODE='23514';
    END IF;
    RETURN result;
END $$;

CREATE FUNCTION resolve_sector(value varchar) RETURNS bigint LANGUAGE plpgsql STRICT AS $$
DECLARE result bigint;
BEGIN
    SELECT id INTO result FROM sector WHERE code=upper(value);
    IF result IS NULL THEN SELECT id INTO result FROM sector WHERE name=value; END IF;
    IF result IS NULL THEN
        INSERT INTO sector(code,name) VALUES(
            CASE WHEN value ~ '^[A-Z][A-Z0-9_]*$' THEN value ELSE 'CUSTOM_' || upper(md5(value)) END,value)
        ON CONFLICT(name) DO UPDATE SET name=excluded.name RETURNING id INTO result;
    END IF;
    RETURN result;
END $$;

CREATE FUNCTION resolve_industry(value varchar) RETURNS bigint LANGUAGE plpgsql STRICT AS $$
DECLARE result bigint;
BEGIN
    SELECT id INTO result FROM industry WHERE code=upper(value);
    IF result IS NULL THEN SELECT id INTO result FROM industry WHERE name=value; END IF;
    IF result IS NULL THEN
        INSERT INTO industry(code,name) VALUES(
            CASE WHEN value ~ '^[A-Z][A-Z0-9_]*$' THEN value ELSE 'CUSTOM_' || upper(md5(value)) END,value)
        ON CONFLICT(name) DO UPDATE SET name=excluded.name RETURNING id INTO result;
    END IF;
    RETURN result;
END $$;

CREATE VIEW catalog_review AS
    SELECT 'country' AS category,id,name FROM country WHERE code IS NULL
    UNION ALL SELECT 'industry',id,name FROM industry WHERE sector_id IS NULL
    UNION ALL SELECT 'sector',id,name FROM sector WHERE left(code,7)='CUSTOM_';

CREATE FUNCTION currency_code(key bigint) RETURNS varchar LANGUAGE sql STABLE STRICT AS $$
    SELECT code FROM currency WHERE id=key
$$;

-- Codes identify currencies across installations. Display names and symbols can change.
CREATE FUNCTION keep_currency_code() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'A currency code cannot be reassigned' USING ERRCODE='23514';
END $$;
CREATE TRIGGER immutable_currency_code BEFORE UPDATE OF code ON currency
FOR EACH ROW WHEN (OLD.code IS DISTINCT FROM NEW.code) EXECUTE FUNCTION keep_currency_code();

CREATE FUNCTION validate_currency_reference() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE denomination bigint;
BEGIN
    IF TG_TABLE_NAME='portfolio' THEN denomination:=NEW.base_currency_id;
    ELSE denomination:=NEW.currency_id;
    END IF;
    IF currency_code(denomination) !~ '^[A-Z]{3}$' THEN
        RAISE EXCEPTION 'Invalid currency for %',TG_TABLE_NAME USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;

-- -----------------------------------------------------------------------------
-- Accounts, sessions and portfolios
-- -----------------------------------------------------------------------------

CREATE TABLE "user" (
    id uuid PRIMARY KEY,
    email varchar(254) NOT NULL UNIQUE CHECK (email = lower(email)),
    password_hash varchar(256) NOT NULL,
    role varchar(10) NOT NULL CHECK (role IN ('USER', 'ADMIN')),
    portfolio_id varchar(64) NOT NULL,
    created_at timestamptz NOT NULL DEFAULT now(),
    display_currency_id bigint REFERENCES currency
);

CREATE TABLE portfolio (
    id varchar(64) PRIMARY KEY CHECK (id ~ '^[a-z0-9][a-z0-9-]*$'),
    name varchar(160) NOT NULL CHECK (btrim(name) <> ''),
    created_at timestamptz NOT NULL DEFAULT now(),
    owner_id uuid NOT NULL REFERENCES "user"(id),
    base_currency_id bigint NOT NULL REFERENCES currency,
    UNIQUE (id, owner_id),
    UNIQUE (id, base_currency_id)
);
CREATE INDEX portfolio_owner_idx ON portfolio (owner_id);
CREATE TRIGGER validate_currency BEFORE INSERT OR UPDATE OF base_currency_id ON portfolio
    FOR EACH ROW EXECUTE FUNCTION validate_currency_reference('ISO');

-- The selected portfolio must belong to this user. Registration creates both in one transaction.
ALTER TABLE "user" ADD FOREIGN KEY (portfolio_id,id) REFERENCES portfolio(id,owner_id)
    DEFERRABLE INITIALLY DEFERRED;

CREATE TABLE sessions (
    token_hash bytea PRIMARY KEY CHECK (octet_length(token_hash) = 32),
    user_id uuid NOT NULL REFERENCES "user"(id) ON DELETE CASCADE,
    expires_at timestamptz NOT NULL
);
CREATE INDEX sessions_expiry_idx ON sessions (expires_at);

CREATE TABLE access_token (
    id uuid PRIMARY KEY,
    user_id uuid NOT NULL REFERENCES "user"(id) ON DELETE CASCADE,
    name varchar(80) NOT NULL CHECK (btrim(name) <> ''),
    token_hash bytea NOT NULL UNIQUE CHECK (octet_length(token_hash) = 32),
    created_at timestamptz NOT NULL DEFAULT now(),
    expires_at timestamptz DEFAULT (now() + interval '30 days') CHECK (expires_at > created_at),
    role varchar(10) NOT NULL DEFAULT 'USER' CHECK (role IN ('USER', 'ADMIN'))
);
CREATE INDEX access_token_owner_idx ON access_token(user_id, expires_at);

-- -----------------------------------------------------------------------------
-- Issuers, instruments and data providers
-- -----------------------------------------------------------------------------

CREATE TABLE organization (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    name varchar(200) NOT NULL UNIQUE CHECK (btrim(name) <> ''),
    description text,
    country_id bigint REFERENCES country(id),
    industry_id bigint REFERENCES industry(id),
    public_id uuid NOT NULL UNIQUE DEFAULT gen_random_uuid()
);

CREATE TABLE organization_identifier (
    organization_id bigint NOT NULL REFERENCES organization(id),
    scheme varchar(32) NOT NULL CHECK (scheme ~ '^[A-Z][A-Z0-9_]*$'),
    identifier varchar(128) NOT NULL CHECK (btrim(identifier)<>''),
    PRIMARY KEY (scheme,identifier),
    CHECK (scheme<>'SEC_CIK' OR (identifier ~ '^[0-9]{10}$' AND identifier<>'0000000000'))
);
-- A company has one SEC CIK. Other installations may have assigned their own
-- UUIDs before the catalogs were joined using the same CIK.
CREATE UNIQUE INDEX one_sec_cik_per_organization ON organization_identifier(organization_id) WHERE scheme='SEC_CIK';

CREATE VIEW organization_profile AS
    SELECT o.*,x.identifier AS sec_cik FROM organization o
    LEFT JOIN organization_identifier x ON x.organization_id=o.id AND x.scheme='SEC_CIK';

CREATE FUNCTION find_organization(uid uuid, label text, cik text) RETURNS bigint LANGUAGE plpgsql STABLE AS $$
DECLARE
    by_id bigint;
    by_cik bigint;
    by_label bigint;
BEGIN
    SELECT id INTO by_id FROM organization WHERE public_id=uid;
    IF by_id IS NULL AND uid IS NOT NULL THEN
        SELECT organization_id INTO by_id FROM organization_identifier WHERE scheme='STOCKIFY_UUID' AND identifier=uid::text;
    END IF;
    SELECT organization_id INTO by_cik FROM organization_identifier WHERE scheme='SEC_CIK' AND identifier=cik;
    SELECT id INTO by_label FROM organization WHERE name=label;
    IF (by_id IS NOT NULL AND by_cik IS NOT NULL AND by_id<>by_cik)
        OR (by_label IS NOT NULL AND by_label<>coalesce(by_id,by_cik))
        OR (uid IS NOT NULL AND by_id IS NULL AND by_cik IS NULL AND by_label IS NOT NULL) THEN
        RAISE EXCEPTION 'Conflicting issuer identities' USING ERRCODE='23505';
    END IF;
    RETURN coalesce(by_id,by_cik,by_label);
END $$;

CREATE TABLE instrument (
    id varchar(96) PRIMARY KEY CHECK (id ~ '^[a-z0-9][a-z0-9._-]*$'),
    isin varchar(12) CHECK (isin IS NULL OR isin ~ '^[A-Z]{2}[A-Z0-9]{9}[0-9]$'),
    symbol varchar(40) NOT NULL CHECK (btrim(symbol) <> ''),
    name varchar(200) NOT NULL CHECK (btrim(name) <> ''),
    kind varchar(20) NOT NULL CHECK (kind IN ('STOCK','ETF','BOND_ETF','FUND','CRYPTO','ETC')),
    created_at timestamptz NOT NULL DEFAULT now(),
    issuer_id bigint REFERENCES organization,
    description text,
    currency_id bigint NOT NULL REFERENCES currency,
    country_id bigint REFERENCES country(id),
    sector_id bigint REFERENCES sector(id)
);
CREATE UNIQUE INDEX instrument_isin_unique ON instrument (isin) WHERE isin IS NOT NULL;
CREATE INDEX instrument_issuer_idx ON instrument(issuer_id) WHERE issuer_id IS NOT NULL;
CREATE TRIGGER validate_currency BEFORE INSERT OR UPDATE OF currency_id ON instrument
    FOR EACH ROW EXECUTE FUNCTION validate_currency_reference('ISO');

CREATE TABLE fund_profile (
    instrument_id varchar(96) PRIMARY KEY REFERENCES instrument,
    benchmark varchar(200),
    expense_ratio_pct numeric(8,5) CHECK (expense_ratio_pct BETWEEN 0 AND 100),
    distribution varchar(24) CHECK (distribution IN ('ACCUMULATING','DISTRIBUTING')),
    replication varchar(100)
);

CREATE TABLE instrument_broker_alias (
    source varchar(20) NOT NULL,
    broker_id varchar(96) NOT NULL,
    broker_name varchar(200) NOT NULL,
    instrument_id varchar(96) NOT NULL REFERENCES instrument,
    PRIMARY KEY (source,broker_id,broker_name)
);

CREATE TABLE watchlist_entry (
    portfolio_id varchar(64) NOT NULL REFERENCES portfolio (id),
    instrument_id varchar(96) NOT NULL REFERENCES instrument (id),
    created_at timestamptz NOT NULL DEFAULT now(),
    PRIMARY KEY (portfolio_id, instrument_id)
);

-- Source strings remain a transport format. Only an external series key depends on a provider.
CREATE TABLE data_provider (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code varchar(64) NOT NULL UNIQUE,
    name text NOT NULL
);
INSERT INTO data_provider(code,name) VALUES ('SEC','SEC EDGAR'),('EODHD','EODHD'),('MANUAL','Manuell');

CREATE TABLE data_source (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    provider_id bigint NOT NULL REFERENCES data_provider,
    external_key varchar(64),
    UNIQUE NULLS NOT DISTINCT(provider_id,external_key)
);

CREATE VIEW source_catalog AS
SELECT s.id,p.code AS provider,s.external_key,
       (p.code || coalesce('.' || s.external_key,''))::varchar(64) AS source
FROM data_source s JOIN data_provider p ON p.id=s.provider_id;

CREATE FUNCTION resolve_source(raw varchar) RETURNS bigint LANGUAGE plpgsql STRICT AS $$
DECLARE
    provider_code text := split_part(raw,'.',1);
    series text := CASE WHEN strpos(raw,'.')>0 THEN substr(raw,strpos(raw,'.')+1) END;
    provider_key bigint;
    result bigint;
BEGIN
    SELECT id INTO provider_key FROM data_provider WHERE code=provider_code;
    IF provider_key IS NULL THEN
        INSERT INTO data_provider(code,name) VALUES (provider_code,provider_code)
        ON CONFLICT(code) DO UPDATE SET code=excluded.code RETURNING id INTO provider_key;
    END IF;
    SELECT id INTO result FROM data_source WHERE provider_id=provider_key AND external_key IS NOT DISTINCT FROM series;
    IF result IS NULL THEN
        INSERT INTO data_source(provider_id,external_key) VALUES (provider_key,series)
        ON CONFLICT(provider_id,external_key) DO UPDATE SET external_key=excluded.external_key RETURNING id INTO result;
    END IF;
    RETURN result;
END $$;

-- Existing venue labels include vendor markets (e.g. US). Only verified MICs belong in mic.
CREATE TABLE exchange (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    code varchar(64) NOT NULL UNIQUE,
    mic varchar(4) UNIQUE CHECK (mic ~ '^[A-Z0-9]{4}$'),
    name text
);

CREATE FUNCTION resolve_exchange(label varchar) RETURNS bigint LANGUAGE plpgsql STRICT AS $$
DECLARE result bigint;
BEGIN
    SELECT id INTO result FROM exchange WHERE code=label;
    IF result IS NULL THEN
        INSERT INTO exchange(code) VALUES(label) ON CONFLICT(code) DO UPDATE SET code=excluded.code
        RETURNING id INTO result;
    END IF;
    RETURN result;
END $$;

CREATE TABLE instrument_valuation (
    instrument_id varchar(96) NOT NULL REFERENCES instrument,
    as_of_date date NOT NULL,
    pe_ttm numeric(38,18) NOT NULL CHECK (pe_ttm > 0),
    source_id bigint NOT NULL REFERENCES data_source,
    PRIMARY KEY(instrument_id,source_id,as_of_date)
);
CREATE INDEX valuation_latest ON instrument_valuation(instrument_id,as_of_date DESC,source_id);
CREATE VIEW valuation_data AS SELECT v.instrument_id,v.as_of_date,s.source,v.pe_ttm
    FROM instrument_valuation v JOIN source_catalog s ON s.id=v.source_id;

-- Lock the referenced kind for concurrent fund/valuation writes.
CREATE FUNCTION enforce_instrument_kind() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    PERFORM 1 FROM instrument WHERE id=NEW.instrument_id AND kind=ANY(TG_ARGV) FOR SHARE;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'Instrument type incompatible with %', TG_TABLE_NAME USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER fund_profile_kind BEFORE INSERT OR UPDATE ON fund_profile
FOR EACH ROW EXECUTE FUNCTION enforce_instrument_kind('FUND','ETF','BOND_ETF');
CREATE TRIGGER valuation_kind BEFORE INSERT OR UPDATE ON instrument_valuation
FOR EACH ROW EXECUTE FUNCTION enforce_instrument_kind('STOCK');

CREATE FUNCTION check_catalog_reclassification() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.kind NOT IN ('FUND','ETF','BOND_ETF') AND EXISTS (
        SELECT 1 FROM fund_profile WHERE instrument_id=NEW.id
        AND num_nonnulls(benchmark,expense_ratio_pct,distribution,replication)>0
    ) THEN
        RAISE EXCEPTION 'Existing fund profile requires a fund type' USING ERRCODE='23514';
    END IF;
    IF NEW.kind NOT IN ('FUND','ETF','BOND_ETF') THEN
        DELETE FROM fund_profile WHERE instrument_id=NEW.id;
    END IF;
    IF NEW.kind <> 'STOCK' AND EXISTS (SELECT 1 FROM instrument_valuation WHERE instrument_id=NEW.id) THEN
        RAISE EXCEPTION 'Historical P/E observations require a stock' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER instrument_reclassification BEFORE UPDATE OF kind ON instrument
FOR EACH ROW WHEN (OLD.kind IS DISTINCT FROM NEW.kind) EXECUTE FUNCTION check_catalog_reclassification();

-- -----------------------------------------------------------------------------
-- Listings, prices and feed selection
-- -----------------------------------------------------------------------------

CREATE TABLE market_listing (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    instrument_id varchar(96) NOT NULL REFERENCES instrument,
    symbol varchar(96) NOT NULL,
    currency_id bigint NOT NULL REFERENCES currency,
    exchange_id bigint NOT NULL REFERENCES exchange,
    UNIQUE(instrument_id,exchange_id,symbol,currency_id)
);
CREATE TRIGGER validate_currency BEFORE INSERT OR UPDATE OF currency_id ON market_listing
    FOR EACH ROW EXECUTE FUNCTION validate_currency_reference('ISO');

CREATE TABLE market_price_feed (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    listing_id bigint NOT NULL REFERENCES market_listing,
    source_id bigint NOT NULL REFERENCES data_source,
    UNIQUE(listing_id,source_id)
);

CREATE TABLE market_price (
    quote_date date NOT NULL CHECK (quote_date BETWEEN DATE '1900-01-01' AND DATE '2100-12-31'),
    open_price numeric(38, 18) CHECK (open_price > 0),
    high_price numeric(38, 18) CHECK (high_price > 0),
    low_price numeric(38, 18) CHECK (low_price > 0),
    close_price numeric(38, 18) NOT NULL CHECK (close_price > 0),
    volume numeric(38, 18) CHECK (volume >= 0),
    created_at timestamptz NOT NULL DEFAULT now(),
    recorded_at timestamptz,
    feed_id bigint NOT NULL REFERENCES market_price_feed,
    adjusted_close numeric(38,18) CHECK (adjusted_close>0),
    source_updated_at timestamptz,
    PRIMARY KEY(feed_id, quote_date),
    CHECK ((open_price IS NULL AND high_price IS NULL AND low_price IS NULL)
        OR (open_price IS NOT NULL AND high_price IS NOT NULL AND low_price IS NOT NULL)),
    CHECK (high_price >= low_price AND high_price >= close_price AND high_price >= open_price),
    CHECK (low_price <= close_price AND low_price <= open_price)
);

CREATE TABLE api_eodhd_feed (
    instrument_id varchar(96) PRIMARY KEY REFERENCES instrument,
    feed_id bigint REFERENCES market_price_feed,
    enabled boolean NOT NULL,
    fundamentals boolean NOT NULL,
    CHECK (feed_id IS NOT NULL OR (NOT enabled AND NOT fundamentals))
);

CREATE FUNCTION check_sync_feed() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.feed_id IS NOT NULL AND NOT EXISTS (
        SELECT FROM market_price_feed f JOIN market_listing l ON l.id=f.listing_id
        JOIN source_catalog s ON s.id=f.source_id
        WHERE f.id=NEW.feed_id AND l.instrument_id=NEW.instrument_id AND s.provider='EODHD'
          AND s.external_key IS NOT NULL
    ) THEN
        RAISE EXCEPTION 'Sync feed must belong to this instrument and provider' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER sync_feed_instrument BEFORE INSERT OR UPDATE ON api_eodhd_feed
    FOR EACH ROW EXECUTE FUNCTION check_sync_feed();

-- A valuation preference is independent of provider credentials and collection jobs.
CREATE TABLE instrument_price_preference (
    instrument_id varchar(96) PRIMARY KEY REFERENCES instrument ON DELETE CASCADE,
    feed_id bigint NOT NULL REFERENCES market_price_feed ON DELETE CASCADE
);

CREATE FUNCTION check_price_preference() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NOT EXISTS (
        SELECT FROM market_price_feed f JOIN market_listing l ON l.id=f.listing_id
        WHERE f.id=NEW.feed_id AND l.instrument_id=NEW.instrument_id
    ) THEN
        RAISE EXCEPTION 'Price feed must belong to this instrument' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER check_price_preference BEFORE INSERT OR UPDATE ON instrument_price_preference
    FOR EACH ROW EXECUTE FUNCTION check_price_preference();

-- A provider suffix such as .US does not identify a trading venue. Reuse an
-- existing mapping or an unambiguous imported series, never the valuation choice.
CREATE FUNCTION ensure_price_feed(asset varchar, provider_source varchar, denomination varchar)
RETURNS bigint LANGUAGE plpgsql AS $$
DECLARE
    listing_key bigint;
    feed_key bigint;
    source_key bigint := resolve_source(provider_source);
    currency_key bigint := resolve_currency(denomination);
    code text;
    matches bigint;
BEGIN
    SELECT external_key INTO code FROM source_catalog WHERE id=source_key AND provider='EODHD';
    IF code IS NOT NULL THEN
        SELECT count(*),coalesce(max(cfg.feed_id),CASE WHEN count(*)=1 THEN min(f.id) END)
        INTO matches,feed_key
        FROM market_listing l JOIN market_price_feed f ON f.listing_id=l.id
        LEFT JOIN api_eodhd_feed cfg ON cfg.instrument_id=l.instrument_id AND cfg.feed_id=f.id
        WHERE l.instrument_id=asset AND l.currency_id=currency_key AND f.source_id=source_key;
        IF feed_key IS NOT NULL THEN RETURN feed_key; END IF;
        IF matches>1 THEN
            RAISE EXCEPTION 'Ambiguous provider listing' USING ERRCODE='21000';
        END IF;
    END IF;
    INSERT INTO market_listing(instrument_id,exchange_id,symbol,currency_id)
    VALUES(asset,resolve_exchange('UNSPECIFIED'),coalesce(regexp_replace(code,'\.[^.]+$',''),asset),currency_key)
    ON CONFLICT (instrument_id,exchange_id,symbol,currency_id) DO UPDATE SET currency_id=excluded.currency_id
    RETURNING id INTO listing_key;
    INSERT INTO market_price_feed(listing_id,source_id) VALUES(listing_key,source_key)
    ON CONFLICT(listing_id,source_id) DO UPDATE SET source_id=excluded.source_id RETURNING id INTO feed_key;
    RETURN feed_key;
END $$;

-- Share ranking and source metadata between catalog and portfolio reads.
CREATE VIEW price_feed_details AS
SELECT l.instrument_id,c.code AS currency,s.source,f.id AS feed_id,cfg.feed_id AS preferred,
       CASE WHEN s.source='MANUAL' THEN CASE WHEN f.id=cfg.feed_id THEN -1 ELSE 0 END
            WHEN f.id=cfg.feed_id THEN 1 ELSE 2 END AS priority
FROM market_price_feed f JOIN market_listing l ON l.id=f.listing_id
JOIN source_catalog s ON s.id=f.source_id JOIN currency c ON c.id=l.currency_id
LEFT JOIN instrument_price_preference cfg ON cfg.instrument_id=l.instrument_id;

CREATE VIEW instrument_price AS
SELECT f.instrument_id,f.currency,f.source,p.quote_date,p.open_price,p.high_price,p.low_price,
       p.close_price,p.volume,p.created_at,p.recorded_at,p.feed_id,p.adjusted_close,f.priority
FROM market_price p JOIN price_feed_details f ON f.feed_id=p.feed_id;

CREATE VIEW preferred_instrument_price AS
SELECT DISTINCT ON (instrument_id,currency,quote_date) * FROM instrument_price
ORDER BY instrument_id,currency,quote_date,priority,feed_id;

-- -----------------------------------------------------------------------------
-- Financial reports and revisions
-- -----------------------------------------------------------------------------

CREATE TABLE report_period (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    organization_id bigint REFERENCES organization,
    unassigned_instrument_id varchar(96) REFERENCES instrument,
    fiscal_year smallint NOT NULL CHECK (fiscal_year BETWEEN 1900 AND 2100),
    fiscal_period varchar(2) NOT NULL CHECK (fiscal_period IN ('FY','Q1','Q2','Q3','Q4')),
    period_end date NOT NULL,
    period_start date CHECK (period_start<=period_end),
    archived_at timestamptz,
    CHECK (num_nonnulls(organization_id,unassigned_instrument_id)=1),
    UNIQUE NULLS NOT DISTINCT (organization_id,unassigned_instrument_id,fiscal_year,fiscal_period,period_end)
);
CREATE INDEX report_period_unassigned ON report_period(unassigned_instrument_id)
    WHERE unassigned_instrument_id IS NOT NULL;

-- A company series is shared. Each class gets its own series for the same period.
-- The series carries the class key once for all of its revisions.
CREATE TABLE report_series (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    period_id bigint NOT NULL REFERENCES report_period,
    source_id bigint NOT NULL REFERENCES data_source,
    currency_id bigint NOT NULL REFERENCES currency,
    instrument_id varchar(96) REFERENCES instrument,
    UNIQUE NULLS NOT DISTINCT (period_id,source_id,currency_id,instrument_id)
);
CREATE INDEX report_series_instrument ON report_series(instrument_id) WHERE instrument_id IS NOT NULL;
CREATE TABLE report_revision (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    series_id bigint NOT NULL REFERENCES report_series,
    revision_no integer NOT NULL CHECK (revision_no>0),
    origin varchar(16) NOT NULL CHECK (origin IN ('ZIP','PROVIDER','MANUAL','CORRECTION')),
    published_on date,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    recorded_by uuid REFERENCES "user",
    document_refs text,
    UNIQUE (series_id,revision_no)
);
CREATE INDEX report_base_latest ON report_revision(series_id,revision_no DESC) WHERE origin<>'CORRECTION';
CREATE INDEX report_correction_latest ON report_revision(series_id,revision_no DESC) WHERE origin='CORRECTION';
CREATE TABLE company_figures (
    revision_id bigint PRIMARY KEY REFERENCES report_revision,
    revenue numeric(38,18) CHECK (revenue>=0),
    operating_income numeric(38,18),
    net_income numeric(38,18),
    total_assets numeric(38,18) CHECK (total_assets>=0),
    free_cash_flow numeric(38,18)
);
CREATE TABLE share_figures (
    revision_id bigint PRIMARY KEY REFERENCES report_revision,
    eps numeric(38,18),
    pe numeric(38,18) CHECK (pe>0),
    book_value_per_share numeric(38,18),
    dividend_per_share numeric(38,18) CHECK (dividend_per_share>=0),
    revenue_growth numeric(38,18),
    operating_margin numeric(38,18),
    net_margin numeric(38,18),
    free_cash_flow_margin numeric(38,18),
    price_book numeric(38,18) CHECK (price_book>0),
    dividend_yield numeric(38,18) CHECK (dividend_yield>=0)
);

CREATE FUNCTION validate_report_series() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF NEW.instrument_id IS NOT NULL AND NOT EXISTS (
        SELECT FROM report_period p JOIN instrument i ON i.id=NEW.instrument_id
        WHERE p.id=NEW.period_id AND (p.unassigned_instrument_id=i.id
            OR (i.kind='STOCK' AND p.organization_id=i.issuer_id))
    ) THEN
        RAISE EXCEPTION 'Class and report owner disagree' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER series_owner BEFORE INSERT OR UPDATE ON report_series
    FOR EACH ROW EXECUTE FUNCTION validate_report_series();

CREATE FUNCTION check_publication() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF EXISTS (SELECT FROM report_series s JOIN report_period p ON p.id=s.period_id
               WHERE s.id=NEW.series_id AND p.period_end>NEW.published_on) THEN
        RAISE EXCEPTION 'Publication precedes period end' USING ERRCODE='23514';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER revision_publication BEFORE INSERT ON report_revision
    FOR EACH ROW EXECUTE FUNCTION check_publication();

CREATE FUNCTION validate_report_figure() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    is_company boolean;
    period_code varchar;
BEGIN
    SELECT s.instrument_id IS NULL,p.fiscal_period INTO is_company,period_code
    FROM report_revision r JOIN report_series s ON s.id=r.series_id
    JOIN report_period p ON p.id=s.period_id WHERE r.id=NEW.revision_id;
    IF is_company<>(TG_TABLE_NAME='company_figures') THEN
        RAISE EXCEPTION 'Metrics do not belong to this series' USING ERRCODE='23514';
    END IF;
    IF TG_TABLE_NAME='share_figures' THEN
        IF NEW.dividend_yield IS NOT NULL AND period_code<>'FY' THEN
            RAISE EXCEPTION 'Dividend yield requires FY' USING ERRCODE='23514';
        END IF;
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER check_figures BEFORE INSERT ON company_figures FOR EACH ROW EXECUTE FUNCTION validate_report_figure();
CREATE TRIGGER check_figures BEFORE INSERT ON share_figures FOR EACH ROW EXECUTE FUNCTION validate_report_figure();

-- Sparse manual corrections survive refreshes. JSON is used only to merge known
-- column names. Stored values are typed NUMERIC columns with constraints.
CREATE VIEW report_history AS
SELECT r.*,jsonb_strip_nulls((CASE WHEN c.revision_id IS NOT NULL THEN to_jsonb(c) ELSE to_jsonb(a) END)-'revision_id') AS metrics
FROM report_revision r
LEFT JOIN company_figures c ON c.revision_id=r.id
LEFT JOIN share_figures a ON a.revision_id=r.id;

-- Optional UTC cutoff for point-in-time queries. A late filing or later correction
-- must not alter what was observable at the requested time.
CREATE FUNCTION report_values_at(known_at timestamptz)
RETURNS TABLE(series_id bigint,instrument_id varchar,period_id bigint,source_id bigint,currency_id bigint,
              published_on date,metrics jsonb,revision_id bigint,corrected boolean)
LANGUAGE sql STABLE AS $$
SELECT s.id AS series_id,s.instrument_id,s.period_id,s.source_id,s.currency_id,
       coalesce(edit.published_on,base.published_on) AS published_on,
       coalesce(base.metrics,'{}'::jsonb) || coalesce(edit.metrics,'{}'::jsonb) AS metrics,
       greatest(base.id,edit.id) AS revision_id,
       coalesce(edit.metrics<>'{}'::jsonb OR edit.published_on IS NOT NULL,false) AS corrected
FROM report_series s
LEFT JOIN LATERAL (
    SELECT * FROM report_history r WHERE r.series_id=s.id AND r.origin<>'CORRECTION'
      AND (known_at IS NULL OR (r.recorded_at<=known_at AND
           (r.published_on IS NULL OR r.published_on<=(known_at AT TIME ZONE 'UTC')::date)))
    ORDER BY r.revision_no DESC LIMIT 1
) base ON true
LEFT JOIN LATERAL (
    SELECT * FROM report_history r WHERE r.series_id=s.id AND r.origin='CORRECTION'
      AND (known_at IS NULL OR (r.recorded_at<=known_at AND
           (r.published_on IS NULL OR r.published_on<=(known_at AT TIME ZONE 'UTC')::date)))
    ORDER BY r.revision_no DESC LIMIT 1
) edit ON true
WHERE base.id IS NOT NULL OR edit.metrics<>'{}'::jsonb
$$;
CREATE VIEW current_report AS SELECT * FROM report_values_at(NULL);

-- Prefer the registered CIK. Without one, do not reuse a report source shared
-- with a different issuer, even when each issuer has only one historical CIK.
CREATE INDEX report_series_source ON report_series(source_id);
CREATE FUNCTION sec_source_cik(issuer bigint, sec_source_id bigint) RETURNS varchar LANGUAGE sql STABLE AS $$
    SELECT s.external_key
    FROM source_catalog s LEFT JOIN organization_profile o ON o.id=issuer
    WHERE s.id=sec_source_id AND s.provider='SEC'
      AND (issuer IS NULL OR o.sec_cik=s.external_key OR (
          o.sec_cik IS NULL AND NOT EXISTS (
              SELECT FROM organization_identifier WHERE scheme='SEC_CIK' AND identifier=s.external_key
          ) AND NOT EXISTS (
              SELECT FROM report_series r JOIN report_period p ON p.id=r.period_id
              WHERE r.source_id=s.id AND p.archived_at IS NULL AND p.organization_id<>issuer
          )
      ))
$$;

CREATE FUNCTION record_report(
    asset varchar, company bigint, yr integer, fp varchar, ends date, published date,
    provider_source varchar, denomination varchar, payload jsonb, mode_name varchar,
    actor uuid DEFAULT NULL, documents text DEFAULT NULL, captured timestamptz DEFAULT NULL,
    expected bigint DEFAULT NULL
) RETURNS boolean LANGUAGE plpgsql AS $$
DECLARE
    owner_key bigint := company;
    provisional varchar;
    period_key bigint;
    starts date := (payload->>'period_start')::date;
    series_key bigint;
    src bigint := resolve_source(provider_source);
    cur bigint := resolve_currency(denomination);
    component text;
    target varchar;
    values_in jsonb;
    base_revision report_history%ROWTYPE;
    prior_revision report_history%ROWTYPE;
    has_metrics boolean := false;
    layer varchar;
    issue_date date;
    rev bigint;
    seq integer;
    written boolean := false;
BEGIN
    IF num_nonnulls(asset,company)<>1 OR published<ends OR mode_name NOT IN ('ZIP','PROVIDER','MANUAL') THEN
        RAISE EXCEPTION 'Invalid report metadata' USING ERRCODE='23514';
    END IF;
    IF ends NOT BETWEEN DATE '1900-01-01' AND DATE '2100-12-31'
        OR provider_source !~ '^[A-Z0-9][A-Z0-9._-]{0,63}$' OR denomination !~ '^[A-Z]{3}$' THEN
        RAISE EXCEPTION 'Invalid report period or source' USING ERRCODE='23514';
    END IF;
    IF asset IS NOT NULL THEN
        SELECT CASE WHEN i.kind='STOCK' THEN i.issuer_id END INTO owner_key FROM instrument i WHERE i.id=asset FOR UPDATE;
        IF owner_key IS NULL THEN provisional:=asset; END IF;
    END IF;
    IF owner_key IS NOT NULL THEN
        PERFORM 1 FROM organization WHERE id=owner_key FOR UPDATE;
    END IF;
    IF mode_name='PROVIDER' AND provider_source LIKE 'SEC.%' AND sec_source_cik(owner_key,src) IS NULL THEN
        RAISE EXCEPTION 'SEC identifier has changed' USING ERRCODE='P0001';
    END IF;
    IF EXISTS (
        SELECT FROM report_period p JOIN report_series s ON s.period_id=p.id
        WHERE p.organization_id IS NOT DISTINCT FROM owner_key AND p.unassigned_instrument_id IS NOT DISTINCT FROM provisional
          AND p.fiscal_year=yr AND p.fiscal_period=fp AND p.period_end<>ends AND s.source_id=src AND s.currency_id=cur
    ) THEN
        RAISE EXCEPTION 'Conflicting period ends for the same report.' USING ERRCODE='P0001';
    END IF;
    SELECT id INTO period_key FROM report_period WHERE organization_id IS NOT DISTINCT FROM owner_key
        AND unassigned_instrument_id IS NOT DISTINCT FROM provisional AND fiscal_year=yr AND fiscal_period=fp
        AND period_end=ends;
    IF period_key IS NULL THEN
        INSERT INTO report_period(organization_id,unassigned_instrument_id,fiscal_year,fiscal_period,period_end)
        VALUES(owner_key,provisional,yr,fp,ends) RETURNING id INTO period_key;
    END IF;

    IF starts IS NOT NULL THEN
        IF EXISTS (SELECT FROM report_period WHERE id=period_key AND period_start<>starts) THEN
            RAISE EXCEPTION 'Conflicting period starts' USING ERRCODE='P0001';
        END IF;
        UPDATE report_period SET period_start=starts WHERE id=period_key AND period_start IS NULL;
    END IF;

    FOREACH component IN ARRAY ARRAY['company','share'] LOOP
        target:=CASE WHEN component='share' THEN asset END;
        IF component='company' THEN
            values_in:=to_jsonb(jsonb_populate_record(NULL::company_figures,payload));
        ELSE
            values_in:=to_jsonb(jsonb_populate_record(NULL::share_figures,payload));
        END IF;
        values_in:=jsonb_strip_nulls(values_in-'revision_id');
        IF values_in='{}'::jsonb AND NOT (component='company' AND company IS NOT NULL AND mode_name='ZIP')
            AND NOT (mode_name='MANUAL' AND provider_source<>'MANUAL' AND coalesce(expected,0)>0
                AND coalesce(payload->>'reset','')=component) THEN
            CONTINUE;
        END IF;
        has_metrics:=true;
        IF component='share' AND asset IS NULL THEN
            RAISE EXCEPTION 'Company row contains share figures' USING ERRCODE='23514';
        END IF;
        INSERT INTO report_series(period_id,source_id,currency_id,instrument_id)
        VALUES(period_key,src,cur,target)
        ON CONFLICT(period_id,source_id,currency_id,instrument_id) DO NOTHING;
        SELECT id INTO STRICT series_key FROM report_series WHERE period_id=period_key
            AND source_id=src AND currency_id=cur AND instrument_id IS NOT DISTINCT FROM target;
        SELECT * INTO base_revision FROM report_history WHERE series_id=series_key AND origin<>'CORRECTION'
            ORDER BY revision_no DESC LIMIT 1;
        IF mode_name='ZIP' AND EXISTS (SELECT FROM current_report WHERE series_id=series_key) THEN
            CONTINUE;
        END IF;
        IF expected IS NOT NULL AND expected<>coalesce(
                (SELECT revision_id FROM current_report WHERE series_id=series_key),0) THEN
            RAISE EXCEPTION 'The report has changed' USING ERRCODE='P0001';
        END IF;

        issue_date:=published;
        layer:=mode_name;
        prior_revision:=base_revision;
        IF mode_name='PROVIDER' THEN
            values_in:=coalesce(base_revision.metrics,'{}'::jsonb) || values_in;
            issue_date:=coalesce(published,base_revision.published_on);
        ELSIF mode_name='MANUAL' AND provider_source<>'MANUAL' THEN
            layer:='CORRECTION';
            -- Store only values that differ from the latest original. Clearing a
            -- field reverts it to the provider value or the calculated fallback.
            SELECT coalesce(jsonb_object_agg(k,v),'{}'::jsonb) INTO values_in
                FROM jsonb_each(values_in) AS fields(k,v) WHERE v IS DISTINCT FROM base_revision.metrics->k;
            IF published IS NOT DISTINCT FROM base_revision.published_on THEN issue_date:=NULL; END IF;
            SELECT * INTO prior_revision FROM report_history WHERE series_id=series_key AND origin='CORRECTION'
                ORDER BY revision_no DESC LIMIT 1;
            IF prior_revision.id IS NULL AND values_in='{}'::jsonb AND issue_date IS NULL THEN CONTINUE; END IF;
        END IF;
        IF prior_revision.metrics=values_in AND prior_revision.published_on IS NOT DISTINCT FROM issue_date
            AND (layer<>'PROVIDER' OR prior_revision.document_refs IS NOT DISTINCT FROM documents) THEN CONTINUE; END IF;
        SELECT coalesce(max(revision_no),0)+1 INTO seq FROM report_revision WHERE series_id=series_key;
        INSERT INTO report_revision(series_id,revision_no,origin,published_on,recorded_by,document_refs,recorded_at)
        VALUES(series_key,seq,layer,issue_date,actor,documents,coalesce(captured,clock_timestamp())) RETURNING id INTO rev;
        values_in:=values_in || jsonb_build_object('revision_id',rev);
        IF component='company' THEN
            INSERT INTO company_figures SELECT * FROM jsonb_populate_record(NULL::company_figures,values_in);
        ELSE
            INSERT INTO share_figures SELECT * FROM jsonb_populate_record(NULL::share_figures,values_in);
        END IF;
        written:=true;
    END LOOP;
    IF NOT has_metrics THEN
        RAISE EXCEPTION 'Missing metrics' USING ERRCODE='23514';
    END IF;
    RETURN written;
END $$;

-- Build one effective observation per instrument. Period identity, not just
-- fiscal year, is part of every join. Company-only reports reach all classes.
CREATE VIEW instrument_report AS
WITH components AS (
    SELECT i.id AS instrument_id, p.id AS period_id, p.organization_id,
           p.fiscal_year,p.fiscal_period,p.period_end,r.source_id,r.currency_id,
           r.instrument_id IS NULL AS shared,r.metrics,r.published_on,r.revision_id,r.corrected
    FROM report_period p JOIN current_report r ON r.period_id=p.id
    JOIN instrument i ON (i.id=p.unassigned_instrument_id OR (i.issuer_id=p.organization_id AND i.kind='STOCK'))
        AND (r.instrument_id IS NULL OR r.instrument_id=i.id)
    WHERE p.archived_at IS NULL
), combined AS (
    SELECT instrument_id,period_id,organization_id,fiscal_year,fiscal_period,period_end,source_id,currency_id,
        max(revision_id) FILTER (WHERE shared) AS company_revision,
        max(revision_id) FILTER (WHERE NOT shared) AS share_revision,
        bool_or(corrected) AS corrected,
        max(published_on) FILTER (WHERE shared) AS company_published_on,
        max(published_on) FILTER (WHERE NOT shared) AS share_published_on,
        coalesce(max(published_on) FILTER (WHERE shared),max(published_on)) AS published_on,
        (array_agg(metrics) FILTER (WHERE shared))[1] AS company_data,
        (array_agg(metrics) FILTER (WHERE NOT shared))[1] AS share_data
    FROM components GROUP BY instrument_id,period_id,organization_id,fiscal_year,fiscal_period,period_end,source_id,currency_id
)
SELECT b.*,s.source,c.code AS currency,coalesce(company_data,'{}'::jsonb)||coalesce(share_data,'{}'::jsonb) AS data
FROM combined b JOIN source_catalog s ON s.id=b.source_id JOIN currency c ON c.id=b.currency_id;

CREATE VIEW reported_fundamentals AS
SELECT b.instrument_id,b.fiscal_year,b.fiscal_period,b.source,b.currency,b.period_end,
       c.revenue,c.operating_income,c.net_income,c.total_assets,c.free_cash_flow,
       a.eps,a.pe,b.published_on,a.book_value_per_share,a.dividend_per_share,
       a.revenue_growth,a.operating_margin,a.net_margin,a.free_cash_flow_margin,a.price_book,a.dividend_yield,
       b.company_revision,b.share_revision,b.corrected,b.company_published_on,b.share_published_on
FROM instrument_report b
CROSS JOIN LATERAL jsonb_populate_record(NULL::company_figures,b.data) c
CROSS JOIN LATERAL jsonb_populate_record(NULL::share_figures,b.data) a;

-- Export company figures and share figures separately.
CREATE VIEW financial_report_export AS
WITH observations AS (
    SELECT r.instrument_id,CASE WHEN r.instrument_id IS NULL THEN p.organization_id END AS organization_id,
           p.fiscal_year,p.fiscal_period,p.period_end,r.published_on,s.source,r.currency_id,r.metrics
    FROM current_report r JOIN report_period p ON p.id=r.period_id JOIN source_catalog s ON s.id=r.source_id
    WHERE p.organization_id IS NOT NULL
    UNION ALL
    SELECT i.instrument_id,NULL::bigint,i.fiscal_year,i.fiscal_period,i.period_end,i.published_on,i.source,i.currency_id,i.data
    FROM instrument_report i WHERE i.organization_id IS NULL
)
SELECT o.instrument_id,o.organization_id,o.fiscal_year,o.fiscal_period,o.period_end,o.published_on,o.source,o.currency_id,
       c.revenue,c.operating_income,c.net_income,c.total_assets,c.free_cash_flow,
       a.eps,a.pe,a.book_value_per_share,a.dividend_per_share,
       a.revenue_growth,a.operating_margin,a.net_margin,a.free_cash_flow_margin,a.price_book,a.dividend_yield
FROM observations o
CROSS JOIN LATERAL jsonb_populate_record(NULL::company_figures,o.metrics) c
CROSS JOIN LATERAL jsonb_populate_record(NULL::share_figures,o.metrics) a;
COMMENT ON VIEW financial_report_export IS
    'Current financial reports including effective corrections, grouped by owner for export.';

CREATE FUNCTION protect_report_history() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'Append a new report revision instead of altering history' USING ERRCODE='23514';
END $$;
CREATE TRIGGER immutable_revision BEFORE UPDATE OR DELETE ON report_revision
    FOR EACH ROW EXECUTE FUNCTION protect_report_history();
CREATE TRIGGER immutable_company BEFORE UPDATE OR DELETE ON company_figures
    FOR EACH ROW EXECUTE FUNCTION protect_report_history();
CREATE TRIGGER immutable_share BEFORE UPDATE OR DELETE ON share_figures
    FOR EACH ROW EXECUTE FUNCTION protect_report_history();

-- Preserve a provisional company's identical history when an issuer already
-- has the same series. Detached series are archived, never mixed into live data.

CREATE FUNCTION assign_report_owner() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE
    provisional report_period%ROWTYPE;
    dest bigint;
BEGIN
    IF OLD.kind='STOCK' AND NEW.kind<>'STOCK' AND EXISTS (
        SELECT FROM report_period WHERE unassigned_instrument_id=NEW.id AND archived_at IS NULL
    ) THEN
        RAISE EXCEPTION 'Historical reports require an explicit reclassification' USING ERRCODE='P0001';
    END IF;
    IF OLD.kind='STOCK' AND OLD.issuer_id IS NOT NULL AND
       (NEW.kind<>'STOCK' OR OLD.issuer_id IS DISTINCT FROM NEW.issuer_id)
       AND EXISTS (SELECT FROM report_period WHERE organization_id=OLD.issuer_id) THEN
        RAISE EXCEPTION 'Historical reports require an explicit issuer migration' USING ERRCODE='P0001';
    END IF;
    IF NEW.kind<>'STOCK' OR NEW.issuer_id IS NULL THEN RETURN NEW; END IF;
    PERFORM 1 FROM organization WHERE id=NEW.issuer_id FOR UPDATE;
    FOR provisional IN SELECT * FROM report_period WHERE unassigned_instrument_id=NEW.id AND archived_at IS NULL LOOP
        IF EXISTS (
            SELECT FROM current_report a JOIN current_report b USING(source_id,currency_id)
            JOIN report_period t ON t.id=b.period_id AND t.organization_id=NEW.issuer_id
            WHERE a.period_id=provisional.id AND t.fiscal_year=provisional.fiscal_year AND t.fiscal_period=provisional.fiscal_period
              AND (t.period_end<>provisional.period_end OR
                   (a.instrument_id IS NULL AND b.instrument_id IS NULL AND
                   (a.metrics<>b.metrics OR a.published_on IS DISTINCT FROM b.published_on)))
        ) THEN
            RAISE EXCEPTION 'Conflicting company reports' USING ERRCODE='P0001';
        END IF;
        SELECT id INTO dest FROM report_period WHERE organization_id=NEW.issuer_id
            AND fiscal_year=provisional.fiscal_year AND fiscal_period=provisional.fiscal_period AND period_end=provisional.period_end;
        IF dest IS NULL THEN
            UPDATE report_period SET organization_id=NEW.issuer_id,unassigned_instrument_id=NULL WHERE id=provisional.id;
        ELSE
            IF EXISTS (SELECT FROM report_period WHERE id=dest AND period_start<>provisional.period_start) THEN
                RAISE EXCEPTION 'Conflicting period starts' USING ERRCODE='P0001';
            END IF;
            UPDATE report_period SET period_start=provisional.period_start WHERE id=dest AND period_start IS NULL;
            UPDATE report_series s SET period_id=dest WHERE period_id=provisional.id AND NOT EXISTS (
                SELECT FROM report_series other WHERE other.period_id=dest AND other.source_id=s.source_id
                  AND other.currency_id=s.currency_id AND other.instrument_id IS NOT DISTINCT FROM s.instrument_id);
            UPDATE report_period SET archived_at=clock_timestamp() WHERE id=provisional.id;
        END IF;
    END LOOP;
    RETURN NEW;
END $$;
CREATE TRIGGER assign_reports AFTER UPDATE OF issuer_id,kind ON instrument FOR EACH ROW
    WHEN (OLD.issuer_id IS DISTINCT FROM NEW.issuer_id OR OLD.kind<>NEW.kind)
    EXECUTE FUNCTION assign_report_owner();

-- -----------------------------------------------------------------------------
-- Foreign exchange and corporate actions
-- -----------------------------------------------------------------------------

CREATE TABLE fx_rate (
    base_currency_id bigint NOT NULL REFERENCES currency,
    rate_date date NOT NULL CHECK (rate_date BETWEEN DATE '1900-01-01' AND DATE '2100-12-31'),
    source_id bigint NOT NULL REFERENCES data_source,
    rate numeric(38,18) NOT NULL CHECK (rate>0 AND rate<'Infinity'::numeric),
    recorded_by uuid REFERENCES "user",
    recorded_at timestamptz NOT NULL DEFAULT now(),
    source_updated_at timestamptz,
    quote_currency_id bigint NOT NULL REFERENCES currency,
    PRIMARY KEY(base_currency_id, quote_currency_id, rate_date, source_id),
    CHECK (base_currency_id <> quote_currency_id),
    CONSTRAINT fx_rate_origin CHECK (recorded_by IS NOT NULL OR source_updated_at IS NOT NULL),
    CONSTRAINT fx_rate_representable CHECK (rate<1e18)
);
CREATE UNIQUE INDEX fx_rate_pair_day ON fx_rate
    (least(base_currency_id,quote_currency_id),greatest(base_currency_id,quote_currency_id),rate_date,source_id);
CREATE INDEX fx_rate_quote ON fx_rate(quote_currency_id,rate_date DESC);
CREATE INDEX fx_rate_source ON fx_rate(source_id);

-- Resolve the newest observation up to the valuation day in either direction.
CREATE FUNCTION fx_leg(src text, dst text, as_of date)
RETURNS TABLE(rate numeric, rate_date date, source text)
LANGUAGE sql STABLE STRICT ROWS 1 AS $$
    SELECT CASE WHEN b.code=src THEN r.rate ELSE round(1.0 / r.rate, 18) END,
           r.rate_date, s.source::text
    FROM currency b CROSS JOIN currency q
    CROSS JOIN LATERAL (
        -- Use the pair/date index and compare sources only on the latest day.
        SELECT obs.rate, obs.rate_date, obs.source_id FROM fx_rate obs
        WHERE obs.base_currency_id=b.id AND obs.quote_currency_id=q.id AND obs.rate_date<=as_of
        ORDER BY obs.rate_date DESC FETCH FIRST ROW WITH TIES
    ) r
    JOIN source_catalog s ON s.id=r.source_id
    WHERE src<>dst AND ((b.code=src AND q.code=dst) OR (b.code=dst AND q.code=src))
    ORDER BY r.rate_date DESC, (s.source='MANUAL') DESC, (b.code=src) DESC, s.source
    LIMIT 1
$$;

-- Prefer a direct pair on ties. The older leg determines the age of a cross rate.
CREATE FUNCTION fx_conversion(src text, dst text, as_of date)
RETURNS TABLE(rate numeric, rate_date date, source text)
LANGUAGE sql STABLE STRICT ROWS 1 AS $$
    SELECT candidate.rate, candidate.rate_date, candidate.source
    FROM (
        SELECT l.*, 0 AS priority FROM fx_leg(src,dst,as_of) l
        UNION ALL
        SELECT round(a.rate*b.rate,18), least(a.rate_date,b.rate_date),
               a.source || ' / ' || b.source || ' via ' || pivot.code, pivot.priority
        FROM (VALUES ('EUR',1),('USD',2)) pivot(code,priority)
        CROSS JOIN LATERAL fx_leg(src,pivot.code,as_of) a
        CROSS JOIN LATERAL fx_leg(pivot.code,dst,as_of) b
        WHERE src<>dst AND pivot.code NOT IN (src,dst)
    ) candidate
    WHERE candidate.rate>0
    ORDER BY candidate.rate_date DESC, candidate.priority LIMIT 1
$$;

CREATE TABLE corporate_action (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    instrument_id varchar(96) NOT NULL REFERENCES instrument,
    ex_date date NOT NULL CHECK (ex_date BETWEEN DATE '1900-01-01' AND DATE '2100-12-31'),
    kind varchar(20) NOT NULL DEFAULT 'SPLIT' CHECK (kind='SPLIT'),
    new_units integer NOT NULL CHECK (new_units>0),
    old_units integer NOT NULL CHECK (old_units>0 AND old_units<>new_units),
    source_id bigint NOT NULL REFERENCES data_source,
    recorded_by uuid REFERENCES "user",
    recorded_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE(instrument_id,ex_date),
    UNIQUE(id,instrument_id,ex_date)
);
COMMENT ON COLUMN corporate_action.recorded_by IS 'NULL for automatic provider and Market Data imports';

-- Multiply integer numerators and denominators before division. Rounding each
-- split separately would distort reverse splits and successive fractional ratios.
CREATE AGGREGATE split_product(numeric) (SFUNC=numeric_mul, STYPE=numeric, INITCOND='1');

-- -----------------------------------------------------------------------------
-- Imports, ledger and settlement amounts
-- -----------------------------------------------------------------------------

CREATE TABLE import_batch (
    id uuid PRIMARY KEY,
    portfolio_id varchar(64) NOT NULL REFERENCES portfolio (id),
    source varchar(20) NOT NULL CHECK (source IN ('TRADE_REPUBLIC', 'CSV')),
    filename varchar(255) NOT NULL,
    received_at timestamptz NOT NULL DEFAULT now(),
    inserted_count integer NOT NULL CHECK (inserted_count >= 0),
    duplicate_count integer NOT NULL CHECK (duplicate_count >= 0),
    conflict_count integer NOT NULL CHECK (conflict_count >= 0),
    original_csv bytea,
    pending_payload jsonb,
    status varchar(12) NOT NULL DEFAULT 'COMPLETED' CHECK (status IN ('UPLOADED','PENDING','COMPLETED')),
    CHECK ((status='PENDING') = (pending_payload IS NOT NULL)),
    UNIQUE(portfolio_id,id,source)
);
CREATE INDEX import_batch_portfolio_received ON import_batch (portfolio_id, received_at DESC);

CREATE TABLE import_instrument_match (
    import_id uuid REFERENCES import_batch(id) ON DELETE CASCADE,
    broker_id varchar(96) NOT NULL,
    isin varchar(12),
    name varchar(200) NOT NULL,
    resolved_id varchar(96) REFERENCES instrument,
    PRIMARY KEY(import_id,broker_id)
);

CREATE TABLE ledger_entry (
    id uuid PRIMARY KEY,
    sequence bigint GENERATED ALWAYS AS IDENTITY UNIQUE,
    portfolio_id varchar(64) NOT NULL REFERENCES portfolio (id),
    instrument_id varchar(96) REFERENCES instrument (id),
    booking_date date NOT NULL CHECK (booking_date BETWEEN DATE '1900-01-01' AND DATE '2100-12-31'),
    booked_at timestamptz,
    type varchar(20) NOT NULL CHECK (type IN ('BUY', 'SELL', 'DIVIDEND', 'INTEREST', 'DEPOSIT', 'WITHDRAWAL', 'FEE', 'TAX', 'TAX_REFUND', 'SPLIT')),
    amount numeric(38, 18) NOT NULL CHECK (amount >= 0),
    fee numeric(38, 18) NOT NULL CHECK (fee >= 0),
    quantity numeric(38, 18),
    unit_price numeric(38, 18),
    source varchar(20) NOT NULL CHECK (source IN ('MANUAL', 'TRADE_REPUBLIC', 'CSV')),
    external_reference varchar(255),
    note varchar(500),
    import_batch_id uuid,
    created_at timestamptz NOT NULL DEFAULT now(),
    voided_at timestamptz,
    currency_id bigint NOT NULL REFERENCES currency,
    voided_by uuid REFERENCES "user"(id),
    void_reason varchar(500),
    corporate_action_id uuid,
    original_currency_id bigint REFERENCES currency,
    original_amount numeric(38,18),
    original_fee numeric(38,18),
    original_unit_price numeric(38,18),
    exchange_rate numeric(38,18),
    settlement_scale smallint,
    FOREIGN KEY (portfolio_id,import_batch_id,source) REFERENCES import_batch(portfolio_id,id,source),
    FOREIGN KEY (corporate_action_id,instrument_id,booking_date)
        REFERENCES corporate_action(id,instrument_id,ex_date),
    CONSTRAINT ledger_portfolio_currency FOREIGN KEY (portfolio_id, currency_id) REFERENCES portfolio(id, base_currency_id),
    CHECK (voided_at IS NOT NULL OR (voided_by IS NULL AND void_reason IS NULL)),
    CHECK (corporate_action_id IS NULL OR type='SPLIT'),
    CONSTRAINT distinct_settlement_currency CHECK (original_currency_id IS NULL OR original_currency_id <> currency_id),
    CONSTRAINT settlement_amounts CHECK (
        num_nonnulls(original_currency_id,original_amount,original_fee,original_unit_price,exchange_rate,settlement_scale)=0
        OR (type<>'SPLIT' AND original_currency_id IS NOT NULL
            AND settlement_scale IS NOT NULL AND settlement_scale BETWEEN 0 AND 4
            AND original_amount IS NOT NULL AND original_amount>0 AND original_amount<'Infinity'::numeric
            AND original_fee IS NOT NULL AND original_fee>=0 AND original_fee<'Infinity'::numeric
            AND exchange_rate IS NOT NULL AND exchange_rate>0 AND exchange_rate<'Infinity'::numeric
            AND amount=round(original_amount*exchange_rate,settlement_scale)
            AND fee=round(original_fee*exchange_rate,settlement_scale)
            AND (original_unit_price IS NULL OR (original_unit_price>0 AND original_unit_price<'Infinity'::numeric))
            AND (original_unit_price IS NULL)=(unit_price IS NULL)
            AND unit_price IS NOT DISTINCT FROM round(original_unit_price*exchange_rate,18))
    ),
    CONSTRAINT ledger_entry_source_reference CHECK (
        (source = 'MANUAL' AND import_batch_id IS NULL)
        OR (source <> 'MANUAL' AND external_reference IS NOT NULL AND btrim(external_reference) <> '' AND import_batch_id IS NOT NULL)
    ),
    CONSTRAINT ledger_entry_type_amount CHECK (
        CASE
            WHEN type IN ('BUY', 'SELL') THEN instrument_id IS NOT NULL AND quantity IS NOT NULL AND quantity > 0
                AND unit_price IS NOT NULL AND unit_price > 0 AND amount > 0
            WHEN type = 'SPLIT' THEN instrument_id IS NOT NULL AND quantity IS NOT NULL AND quantity <> 0
                AND unit_price IS NULL AND amount = 0 AND fee = 0
            WHEN type = 'DIVIDEND' THEN instrument_id IS NOT NULL AND quantity IS NULL AND unit_price IS NULL AND amount > 0
            ELSE quantity IS NULL AND unit_price IS NULL AND amount > 0
        END
    )
);

CREATE UNIQUE INDEX ledger_entry_active_reference
    ON ledger_entry (portfolio_id, source, external_reference) WHERE voided_at IS NULL AND external_reference IS NOT NULL;

CREATE INDEX ledger_entry_active_chronology
    ON ledger_entry (portfolio_id, booking_date, booked_at, sequence) WHERE voided_at IS NULL;

CREATE INDEX ledger_entry_active_instrument
    ON ledger_entry (portfolio_id, instrument_id, booking_date) WHERE voided_at IS NULL AND instrument_id IS NOT NULL;
CREATE UNIQUE INDEX ledger_active_portable_reference ON ledger_entry(portfolio_id,external_reference)
    WHERE voided_at IS NULL AND source<>'MANUAL'
      AND (external_reference LIKE 'tr:%' OR external_reference LIKE 'stockify:%');
CREATE INDEX ledger_import_idx ON ledger_entry(import_batch_id) WHERE import_batch_id IS NOT NULL;
CREATE UNIQUE INDEX one_active_action_per_portfolio ON ledger_entry(portfolio_id,corporate_action_id)
    WHERE voided_at IS NULL AND corporate_action_id IS NOT NULL;

-- -----------------------------------------------------------------------------
-- Portfolio valuation, splits and catalog queries
-- -----------------------------------------------------------------------------

-- Without a lower bound only the last observation on each feed is needed.
-- All observations on one feed share a currency, and FX carries forward:
-- if there is no rate at the latest quote, earlier quotes lack one too.
CREATE FUNCTION portfolio_prices(book_id varchar, quote_through date, ledger_through date, quote_from date DEFAULT NULL)
RETURNS TABLE(instrument_id varchar, quote_date date, source text, close_price numeric,
              original_currency text, original_price numeric, exchange_rate numeric, rate_date date, fx_source text)
LANGUAGE sql STABLE AS $$
    WITH holdings AS (
        SELECT DISTINCT e.instrument_id FROM ledger_entry e
        WHERE e.portfolio_id=book_id AND e.instrument_id IS NOT NULL
          AND e.booking_date<=ledger_through AND e.voided_at IS NULL
    ), candidates AS MATERIALIZED (
        SELECT feed.*,p.quote_date,p.close_price,c.code AS base_currency
        FROM holdings h JOIN price_feed_details feed ON feed.instrument_id=h.instrument_id
        JOIN portfolio book ON book.id=book_id JOIN currency c ON c.id=book.base_currency_id
        CROSS JOIN LATERAL (
            SELECT q.quote_date,q.close_price FROM market_price q
            WHERE q.feed_id=feed.feed_id AND q.quote_date BETWEEN coalesce(quote_from,'-infinity'::date) AND quote_through
            ORDER BY q.quote_date DESC LIMIT CASE WHEN quote_from IS NULL THEN 1 END
        ) p
    ), rates AS MATERIALIZED (
        SELECT pair.*,fx.rate,fx.rate_date,fx.source
        FROM (SELECT DISTINCT currency,base_currency,quote_date FROM candidates WHERE currency<>base_currency) pair
        CROSS JOIN LATERAL fx_conversion(pair.currency,pair.base_currency,pair.quote_date) fx
    )
    SELECT DISTINCT ON (p.instrument_id,CASE WHEN quote_from IS NOT NULL THEN p.quote_date END)
        p.instrument_id,p.quote_date,p.source::text,p.close_price*coalesce(f.rate,1),
        p.currency::text,p.close_price,f.rate,f.rate_date,f.source
    FROM candidates p LEFT JOIN rates f USING(currency,base_currency,quote_date)
    WHERE p.currency=p.base_currency OR f.rate IS NOT NULL
    ORDER BY p.instrument_id,CASE WHEN quote_from IS NOT NULL THEN p.quote_date END,p.quote_date DESC,
        CASE WHEN p.preferred IS NOT NULL THEN p.priority END,
        (p.currency=p.base_currency) DESC,p.priority,p.feed_id
$$;

-- Replay the journal and the catalog together, once per instrument. AVAILABLE
-- and WAITING still describe the order for explicit bookings. Both are already
-- effective for valuation. A real booking replaces that day's computed delta.
CREATE FUNCTION portfolio_splits(book_id varchar)
RETURNS TABLE(action_id uuid, instrument_id varchar, ex_date date, new_units integer, old_units integer,
              provider_source varchar, before_units numeric, after_units numeric, state text, entry_id uuid)
LANGUAGE plpgsql STABLE AS $$
DECLARE
    event record;
    current_id varchar;
    units numeric;
    uncertain boolean;
    pending boolean;
BEGIN
    FOR event IN
        WITH journal AS MATERIALIZED (
            SELECT l.instrument_id, l.booking_date, l.type, l.quantity, l.booked_at, l.sequence,
                   l.id, l.corporate_action_id
            FROM ledger_entry l WHERE l.portfolio_id=book_id AND l.voided_at IS NULL
              AND l.type IN ('BUY','SELL','SPLIT')
        ), actions AS (
            SELECT a.*, d.source, booked.id AS booking, booked.corporate_action_id AS linked,
                   h.last_linked
            FROM (SELECT j.instrument_id, max(j.booking_date) FILTER (WHERE j.corporate_action_id IS NOT NULL) last_linked
                  FROM journal j GROUP BY j.instrument_id) h
            JOIN corporate_action a ON a.instrument_id=h.instrument_id
            JOIN source_catalog d ON d.id=a.source_id
            LEFT JOIN (SELECT DISTINCT ON (j.instrument_id,j.booking_date) j.*
                       FROM journal j WHERE j.type='SPLIT' ORDER BY j.instrument_id,j.booking_date,j.sequence) booked
                ON booked.instrument_id=a.instrument_id AND booked.booking_date=a.ex_date
        )
        SELECT coalesce(j.instrument_id,a.instrument_id) AS asset, j.type AS kind, j.quantity AS delta,
               j.booked_at, j.sequence, a.id AS action, a.ex_date, a.new_units, a.old_units, a.source,
               a.booking, a.linked, a.last_linked
        FROM journal j FULL JOIN actions a ON j.id=a.booking
        ORDER BY coalesce(j.instrument_id,a.instrument_id), coalesce(j.booking_date,a.ex_date),
                 a.id IS NULL, j.booked_at NULLS LAST, j.sequence
    LOOP
        IF current_id IS DISTINCT FROM event.asset THEN
            current_id := event.asset;
            units := 0;
            uncertain := false;
            pending := false;
        END IF;
        IF event.action IS NOT NULL AND (units>0 OR uncertain OR event.booking IS NOT NULL) THEN
            action_id := event.action;
            instrument_id := current_id;
            ex_date := event.ex_date;
            new_units := event.new_units;
            old_units := event.old_units;
            provider_source := event.source;
            entry_id := event.booking;
            before_units := units;
            after_units := round(units*new_units/old_units,18);
            IF event.booking IS NOT NULL THEN
                state := CASE WHEN event.linked IS NULL THEN 'BOOKED' ELSE 'APPLIED' END;
                after_units := units+event.delta;
            ELSIF ex_date>current_date THEN
                state := 'UPCOMING';
            ELSIF uncertain OR units<=0 OR after_units>=1e20 OR event.last_linked>ex_date
                  OR mod(units*new_units*1000000000000000000::numeric,old_units)<>0 THEN
                state := 'REVIEW';
                uncertain := true;
            ELSE
                state := CASE WHEN pending THEN 'WAITING' ELSE 'AVAILABLE' END;
                units := after_units;
                pending := true;
            END IF;
            RETURN NEXT;
        END IF;
        IF event.kind IS NOT NULL THEN
            IF event.kind='SPLIT' AND units<=0 THEN uncertain := true; END IF;
            units := units + CASE WHEN event.kind='SELL' THEN -event.delta ELSE event.delta END;
            IF units<0 OR (event.kind='SPLIT' AND units=0) THEN uncertain := true; END IF;
        END IF;
    END LOOP;
END $$;

-- Only real journal rows have an id. A missing delta requests review instead
-- of silently valuing an uncertain quantity at a post-split price.
CREATE FUNCTION portfolio_events(book_id varchar, through_date date)
RETURNS TABLE(id uuid, sequence bigint, booking_date date, booked_at timestamptz, type varchar,
              amount numeric, fee numeric, quantity numeric, unit_price numeric, source varchar,
              instrument_id varchar, opening_split boolean)
LANGUAGE sql STABLE AS $$
    WITH actions AS MATERIALIZED (SELECT * FROM portfolio_splits(book_id))
    SELECT l.id, l.sequence, l.booking_date, l.booked_at, l.type, l.amount, l.fee,
           l.quantity, l.unit_price, l.source, l.instrument_id, a.entry_id IS NOT NULL
    FROM ledger_entry l LEFT JOIN actions a ON a.entry_id=l.id
    WHERE l.portfolio_id=book_id AND l.booking_date<=through_date AND l.voided_at IS NULL
    UNION ALL
    SELECT NULL, 0, a.ex_date, NULL, 'SPLIT', 0, 0,
           CASE WHEN a.state<>'REVIEW' THEN a.after_units-a.before_units END,
           NULL, a.provider_source, a.instrument_id, true
    FROM actions a WHERE a.ex_date<=through_date AND a.state IN ('AVAILABLE','WAITING','REVIEW')
$$;

-- Use the same price basis for chart pages, last prices and comparisons,
-- regardless of which part of the price history was requested.
CREATE FUNCTION split_adjusted_price(asset varchar, quoted date, price numeric)
RETURNS numeric LANGUAGE sql STABLE STRICT AS $$
    SELECT round(price*split_product(a.old_units)/split_product(a.new_units),18)
    FROM corporate_action a
    WHERE a.instrument_id=asset AND a.ex_date>quoted AND a.ex_date<=current_date
$$;

-- All application writes lock the portfolio. Preserve an applied split's
-- opening balance until it is explicitly voided and recalculated.
CREATE FUNCTION protect_split_booking() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_OP='UPDATE' AND OLD.voided_at IS NOT NULL AND NEW.voided_at IS NOT NULL THEN RETURN NEW; END IF;
    IF NEW.type NOT IN ('BUY','SELL','SPLIT') THEN RETURN NEW; END IF;
    PERFORM 1 FROM portfolio WHERE id=NEW.portfolio_id FOR UPDATE;
    IF EXISTS (SELECT FROM ledger_entry l WHERE l.portfolio_id=NEW.portfolio_id
            AND l.instrument_id=NEW.instrument_id AND l.voided_at IS NULL
            AND l.corporate_action_id IS NOT NULL AND l.id<>NEW.id AND
            (l.booking_date>NEW.booking_date OR (l.booking_date=NEW.booking_date AND NEW.type='SPLIT'))) THEN
        RAISE EXCEPTION 'Existing split would be invalidated' USING ERRCODE='P6001';
    END IF;
    IF NEW.corporate_action_id IS NOT NULL AND NEW.voided_at IS NULL AND NOT EXISTS (
        SELECT FROM portfolio_splits(NEW.portfolio_id) s WHERE s.action_id=NEW.corporate_action_id
            AND s.state='AVAILABLE' AND s.after_units-s.before_units=NEW.quantity
    ) THEN
        RAISE EXCEPTION 'Invalid split entitlement' USING ERRCODE='P6001';
    END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER check_split_booking BEFORE INSERT OR UPDATE OF voided_at,portfolio_id,instrument_id,type,quantity,
    booking_date,booked_at,corporate_action_id ON ledger_entry
    FOR EACH ROW EXECUTE FUNCTION protect_split_booking();

-- Corrections to the basis of an applied action must use the void-and-rebook path.
CREATE FUNCTION protect_split_history() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    IF TG_TABLE_NAME='corporate_action' THEN
        IF EXISTS (SELECT FROM ledger_entry WHERE corporate_action_id=OLD.id) THEN
            RAISE EXCEPTION 'Cannot change a referenced split' USING ERRCODE='P6001';
        END IF;
    ELSIF OLD.corporate_action_id IS NOT NULL OR
          (OLD.voided_at IS NULL AND OLD.type IN ('BUY','SELL','SPLIT') AND EXISTS (
              SELECT FROM ledger_entry l WHERE l.portfolio_id=OLD.portfolio_id AND l.instrument_id=OLD.instrument_id
                AND l.corporate_action_id IS NOT NULL AND l.voided_at IS NULL AND l.booking_date>OLD.booking_date
          )) THEN
        RAISE EXCEPTION 'Cannot rewrite split history' USING ERRCODE='P6001';
    END IF;
    IF TG_OP='DELETE' THEN RETURN OLD; END IF;
    RETURN NEW;
END $$;
CREATE TRIGGER protect_action BEFORE UPDATE ON corporate_action
    FOR EACH ROW EXECUTE FUNCTION protect_split_history();
CREATE TRIGGER protect_action_basis BEFORE DELETE OR UPDATE OF portfolio_id,instrument_id,type,quantity,
    booking_date,booked_at,corporate_action_id ON ledger_entry
    FOR EACH ROW EXECUTE FUNCTION protect_split_history();

-- Keep the last quoted price and the daily comparison in consistent units,
-- even when no new quote has arrived since the ex-date.
CREATE VIEW instrument_catalog AS
SELECT i.id,i.isin,i.symbol,i.name,i.kind,denomination.code AS currency,coalesce(parent.name,explicit_sector.name) sector,
       domicile.name AS country,i.created_at,i.description,v.pe_ttm,
       split_adjusted_price(i.id,q.quote_date,q.close_price)::numeric(38,18) close_price,
       q.quote_date,q.currency quote_currency,q.source quote_source,
       (q.close_price*change.new_units-prev.close_price*change.old_units)*100/
           (prev.close_price*change.old_units) AS daily_change_pct
FROM instrument i JOIN currency denomination ON denomination.id=i.currency_id LEFT JOIN organization o ON o.id=i.issuer_id
LEFT JOIN country domicile ON domicile.id=i.country_id
LEFT JOIN industry branch ON branch.id=o.industry_id
LEFT JOIN sector parent ON parent.id=branch.sector_id
LEFT JOIN sector explicit_sector ON explicit_sector.id=i.sector_id
LEFT JOIN LATERAL (
    SELECT pe_ttm FROM valuation_data
    WHERE instrument_id=i.id AND as_of_date<=current_date ORDER BY as_of_date DESC,source LIMIT 1
) v ON true
LEFT JOIN LATERAL (
    SELECT p.close_price,p.quote_date,p.currency,p.source FROM instrument_price p
    WHERE p.instrument_id=i.id AND p.quote_date<=current_date
    ORDER BY p.quote_date DESC,p.priority,p.feed_id LIMIT 1
) q ON true
LEFT JOIN LATERAL (
    SELECT p.quote_date,p.close_price FROM instrument_price p
    WHERE p.instrument_id=i.id AND p.currency=q.currency AND p.quote_date<q.quote_date
    ORDER BY p.quote_date DESC,p.priority,p.feed_id LIMIT 1
) prev ON true
CROSS JOIN LATERAL (
    SELECT split_product(a.old_units) AS old_units,split_product(a.new_units) AS new_units
    FROM corporate_action a WHERE a.instrument_id=i.id AND a.ex_date>prev.quote_date AND a.ex_date<=q.quote_date
) change;

CREATE FUNCTION stocks_with_falling_pe(r_owner uuid,r_portfolio varchar,r_from date,r_to date,r_source varchar,adjusted boolean DEFAULT false)
RETURNS TABLE(instrument_id varchar,feed_id bigint,currency varchar,pe_before numeric,pe_after numeric,close_before numeric,close_after numeric)
LANGUAGE sql STABLE AS $$
    WITH holdings AS (
        SELECT e.instrument_id FROM portfolio p
        CROSS JOIN LATERAL portfolio_events(p.id,r_to) e
        WHERE p.owner_id=r_owner AND p.id=r_portfolio AND e.type IN ('BUY','SELL','SPLIT')
        GROUP BY e.instrument_id HAVING bool_and(e.quantity IS NOT NULL)
            AND sum(CASE e.type WHEN 'SELL' THEN -e.quantity ELSE e.quantity END)>0
    )
    SELECT i.id,quotes.feed_id,quotes.currency,a.pe_ttm,b.pe_ttm,quotes.first_close,quotes.last_close
    FROM holdings h JOIN instrument i ON i.id=h.instrument_id AND i.kind='STOCK'
    JOIN valuation_data a ON a.instrument_id=i.id AND a.as_of_date=r_from AND a.source=r_source
    JOIN valuation_data b ON b.instrument_id=i.id AND b.as_of_date=r_to AND b.source=a.source
    JOIN LATERAL (
        SELECT x.feed_id,x.currency,
            CASE WHEN adjusted THEN x.adjusted_close ELSE split_adjusted_price(x.instrument_id,r_from,x.close_price) END first_close,
            CASE WHEN adjusted THEN y.adjusted_close ELSE split_adjusted_price(x.instrument_id,r_to,y.close_price) END last_close
        FROM instrument_price x JOIN market_price y ON y.feed_id=x.feed_id AND y.quote_date=r_to
        WHERE x.instrument_id=i.id AND x.quote_date=r_from
          AND (NOT adjusted OR (x.adjusted_close IS NOT NULL AND y.adjusted_close IS NOT NULL))
        ORDER BY x.priority,x.feed_id LIMIT 1
    ) quotes ON true
    WHERE r_from<r_to AND b.pe_ttm<a.pe_ttm AND quotes.last_close>quotes.first_close
$$;

-- -----------------------------------------------------------------------------
-- Provider usage and synchronization
-- -----------------------------------------------------------------------------

-- Only billable credits and provider-enforced pauses survive a restart.
-- Keys and plan limits belong to deployment configuration.
CREATE TABLE api_provider_usage (
    provider text PRIMARY KEY,
    utc_day date NOT NULL,
    credits_used integer NOT NULL CHECK (credits_used >= 0),
    blocked_until timestamptz
);

INSERT INTO api_provider_usage (provider, utc_day, credits_used)
VALUES ('EODHD', (now() AT TIME ZONE 'UTC')::date, 0);

CREATE TABLE api_report_sync (
    instrument_id varchar(96) NOT NULL REFERENCES instrument,
    last_imported_at timestamptz NOT NULL,
    source_id bigint NOT NULL REFERENCES data_source,
    PRIMARY KEY(instrument_id,source_id)
);

CREATE TABLE market_sync_run (
    id uuid PRIMARY KEY,
    mode text NOT NULL CHECK (mode IN ('PRICES', 'EODHD_REPORTS', 'SEC_REPORTS')),
    scheduled boolean NOT NULL,
    state text NOT NULL DEFAULT 'RUNNING' CHECK (state IN ('RUNNING', 'FINISHED', 'STOPPED')),
    started_at timestamptz NOT NULL DEFAULT now(),
    finished_at timestamptz,
    stop_reason text,
    waiting_until timestamptz,
    lease_id uuid,
    lease_until timestamptz,
    sync_source text NOT NULL CHECK (sync_source IN ('MARKET_DATA','DIRECT')),
    CHECK ((state = 'RUNNING') = (finished_at IS NULL)),
    CHECK ((state = 'STOPPED') = (stop_reason IS NOT NULL)),
    CHECK ((lease_id IS NULL) = (lease_until IS NULL)),
    CHECK (state = 'RUNNING' OR (lease_id IS NULL AND waiting_until IS NULL))
);
CREATE UNIQUE INDEX one_active_market_sync ON market_sync_run(state) WHERE state = 'RUNNING';
CREATE INDEX market_sync_recent ON market_sync_run(started_at DESC, id);

-- The original catalogue key is historical evidence. Deleting a catalogue entry must
-- neither erase the result nor cause a pending item to target a different listing.
CREATE TABLE market_sync_item (
    run_id uuid NOT NULL REFERENCES market_sync_run ON DELETE CASCADE,
    position integer NOT NULL CHECK (position >= 0),
    instrument_id varchar(96) NOT NULL,
    mapping_hash char(64) NOT NULL,
    state text CHECK (state IN ('SAVED', 'NO_DATA', 'FAILED')),
    saved integer NOT NULL DEFAULT 0 CHECK (saved >= 0),
    message text,
    prices_checkpoint integer CHECK (prices_checkpoint >= 0),
    interruptions integer NOT NULL DEFAULT 0 CHECK (interruptions >= 0),
    splits_checkpoint integer CHECK (splits_checkpoint >= 0),
    latest_price_date date,
    PRIMARY KEY (run_id, position),
    UNIQUE (run_id, instrument_id),
    CHECK (saved = 0 OR (state IS NOT NULL AND state <> 'NO_DATA'))
);
CREATE INDEX market_sync_failures ON market_sync_item(run_id) WHERE state = 'FAILED';
CREATE INDEX market_sync_pending ON market_sync_item(run_id, position) WHERE state IS NULL;

-- The synchronous instrument endpoint exposes just its last execution.
CREATE TABLE instrument_sync_status (
    instrument_id varchar(96) PRIMARY KEY REFERENCES instrument(id) ON DELETE CASCADE,
    execution_id uuid NOT NULL,
    state text NOT NULL CHECK (state IN ('RUNNING', 'SUCCESS', 'PARTIAL', 'FAILED', 'NO_DATA')),
    from_date date NOT NULL,
    to_date date NOT NULL CHECK (to_date >= from_date),
    started_at timestamptz NOT NULL,
    finished_at timestamptz,
    prices_upserted integer NOT NULL DEFAULT 0 CHECK (prices_upserted >= 0),
    fundamentals_upserted integer NOT NULL DEFAULT 0 CHECK (fundamentals_upserted >= 0),
    failure_stage text,
    failure_code text,
    failure_message text,
    splits_upserted integer NOT NULL DEFAULT 0 CHECK (splits_upserted >= 0),
    latest_price_date date,
    CHECK ((state = 'RUNNING') = (finished_at IS NULL))
);

-- A different service starts with a full snapshot. Keys never enter this table.
CREATE TABLE market_data_pull (
    endpoint text PRIMARY KEY,
    state text NOT NULL CHECK (state IN ('QUEUED','RUNNING','SUCCEEDED','FAILED')),
    requested_at timestamptz NOT NULL DEFAULT now(),
    started_at timestamptz,
    finished_at timestamptz,
    watermark timestamptz,
    lease uuid,
    lease_until timestamptz,
    changed bigint NOT NULL DEFAULT 0 CHECK (changed >= 0),
    error text,
    full_sync boolean NOT NULL DEFAULT false,
    stage text CHECK (stage IN ('DOWNLOADING', 'IMPORTING')),
    CHECK ((state='RUNNING')=(lease IS NOT NULL)),
    CHECK ((lease IS NULL)=(lease_until IS NULL)),
    CHECK ((state='FAILED')=(error IS NOT NULL)),
    CHECK ((state IN ('SUCCEEDED','FAILED'))=(finished_at IS NOT NULL))
);

-- -----------------------------------------------------------------------------
-- Notifications and price alerts
-- -----------------------------------------------------------------------------

CREATE TABLE notification (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES "user"(id) ON DELETE CASCADE,
    type varchar(64) NOT NULL,
    title varchar(160) NOT NULL CHECK (btrim(title) <> ''),
    body varchar(4000) NOT NULL CHECK (btrim(body) <> ''),
    created_at timestamptz NOT NULL DEFAULT statement_timestamp(),
    read_at timestamptz
);

CREATE INDEX notification_inbox ON notification (user_id, created_at DESC, id DESC);
CREATE INDEX notification_unread ON notification (user_id, created_at DESC, id DESC) WHERE read_at IS NULL;

CREATE TABLE price_alert (
    id uuid PRIMARY KEY DEFAULT gen_random_uuid(),
    user_id uuid NOT NULL REFERENCES "user"(id) ON DELETE CASCADE,
    instrument_id varchar(96) NOT NULL REFERENCES instrument,
    currency_id bigint NOT NULL REFERENCES currency,
    rule varchar(16) NOT NULL CHECK (rule IN ('AT_OR_ABOVE', 'AT_OR_BELOW', 'DRAWDOWN')),
    threshold numeric(38,18) NOT NULL CHECK (threshold > 0 AND (rule <> 'DRAWDOWN' OR threshold < 100)),
    basis_date date NOT NULL DEFAULT current_date,
    created_at timestamptz NOT NULL DEFAULT now(),
    checked_at timestamptz,
    quote_date date,
    close_price numeric(38,18),
    peak_price numeric(38,18),
    triggered_at timestamptz,
    CHECK (triggered_at IS NULL OR quote_date IS NOT NULL)
);
CREATE INDEX price_alert_owner ON price_alert (user_id, created_at DESC);
CREATE INDEX price_alert_active ON price_alert (instrument_id, currency_id) WHERE triggered_at IS NULL;

-- Only the newest quote on each feed is needed to detect a changed series.
CREATE FUNCTION price_alert_latest(asset varchar, denomination varchar)
RETURNS TABLE(quote_date date, close_price numeric) LANGUAGE sql STABLE AS $$
    SELECT q.quote_date, split_adjusted_price(asset, q.quote_date, q.close_price)
    FROM price_feed_details f
    CROSS JOIN LATERAL (
        SELECT p.quote_date, p.close_price FROM market_price p
        WHERE p.feed_id=f.feed_id AND p.quote_date<=current_date
        ORDER BY p.quote_date DESC LIMIT 1
    ) q
    WHERE f.instrument_id=asset AND f.currency=denomination
    ORDER BY q.quote_date DESC, f.priority, f.feed_id LIMIT 1
$$;

-- Include the previous 363 calendar days before filtering the window results.
-- A newly created alert starts with the latest close, never a historical hit.
CREATE FUNCTION price_alert_history(asset varchar, denomination varchar, first_day date)
RETURNS TABLE(quote_date date, close_price numeric, peak_price numeric) LANGUAGE sql STABLE AS $$
    WITH daily AS MATERIALIZED (
        SELECT p.quote_date, split_adjusted_price(asset, p.quote_date, p.close_price) AS price
        FROM preferred_instrument_price p
        WHERE p.instrument_id=asset AND p.currency=denomination
          AND p.quote_date BETWEEN first_day - 363 AND current_date
    ), peaks AS (
        SELECT d.*, max(d.price) OVER (ORDER BY d.quote_date
            RANGE BETWEEN INTERVAL '363 days' PRECEDING AND CURRENT ROW) AS peak
        FROM daily d
    )
    SELECT p.quote_date, p.price, p.peak FROM peaks p WHERE p.quote_date>=first_day
    ORDER BY p.quote_date
$$;
