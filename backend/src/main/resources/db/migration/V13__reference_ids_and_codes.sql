-- Reference IDs are local. ZIP files carry codes. Existing free-text labels remain usable.
DROP TRIGGER register_references ON instrument;
DROP FUNCTION register_instrument_references();
DROP TRIGGER register_references ON organization;
DROP FUNCTION register_organization_references();
DROP TRIGGER register_references ON portfolio;
DROP FUNCTION register_portfolio_references();
DROP TRIGGER register_references ON ledger_entry;
DROP FUNCTION register_ledger_entry_references();
DROP TRIGGER register_references ON market_listing;
DROP FUNCTION register_market_listing_references();
DROP TRIGGER register_references ON financial_report;
DROP FUNCTION register_financial_report_references();
ALTER TABLE instrument DROP CONSTRAINT instrument_currency_fkey;
ALTER TABLE portfolio DROP CONSTRAINT portfolio_base_currency_fkey;
ALTER TABLE ledger_entry DROP CONSTRAINT ledger_entry_currency_fkey;
ALTER TABLE market_listing DROP CONSTRAINT market_listing_currency_fkey;
ALTER TABLE financial_report DROP CONSTRAINT financial_report_currency_fkey;

ALTER TABLE currency DROP CONSTRAINT currency_pkey,
    ADD COLUMN id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    ADD COLUMN name text,
    ADD COLUMN symbol text,
    ADD UNIQUE(code),
    ADD UNIQUE(id,code);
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
    ('DEM', 'Deutsche Mark', 'DM')
ON CONFLICT(code) DO UPDATE SET name=excluded.name, symbol=excluded.symbol;
UPDATE currency SET name=code WHERE name IS NULL;
ALTER TABLE currency ALTER COLUMN name SET NOT NULL;

CREATE FUNCTION resolve_currency(value varchar) RETURNS bigint LANGUAGE plpgsql STRICT AS $$
DECLARE result bigint;
BEGIN
    SELECT id INTO result FROM currency WHERE code=value;
    IF result IS NULL THEN
        INSERT INTO currency(code,name) VALUES(value,value)
        ON CONFLICT(code) DO UPDATE SET code=excluded.code RETURNING id INTO result;
    END IF;
    RETURN result;
END $$;

-- Existing price/report uniqueness rules and the EUR ledger checks use the code.
-- A composite FK enforces that this code and the referenced ID always agree.
CREATE FUNCTION assign_currency_id() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    NEW.currency_id := resolve_currency(NEW.currency);
    RETURN NEW;
END $$;
CREATE FUNCTION assign_base_currency_id() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    NEW.base_currency_id := resolve_currency(NEW.base_currency);
    RETURN NEW;
END $$;
ALTER TABLE instrument ADD COLUMN currency_id bigint;
UPDATE instrument f SET currency_id=c.id FROM currency c WHERE f.currency=c.code;
ALTER TABLE instrument ALTER COLUMN currency_id SET NOT NULL,
    ADD FOREIGN KEY (currency_id,currency) REFERENCES currency(id,code);
CREATE TRIGGER assign_currency BEFORE INSERT OR UPDATE OF currency ON instrument
FOR EACH ROW EXECUTE FUNCTION assign_currency_id();
ALTER TABLE portfolio ADD COLUMN base_currency_id bigint;
UPDATE portfolio f SET base_currency_id=c.id FROM currency c WHERE f.base_currency=c.code;
ALTER TABLE portfolio ALTER COLUMN base_currency_id SET NOT NULL,
    ADD FOREIGN KEY (base_currency_id,base_currency) REFERENCES currency(id,code);
CREATE TRIGGER assign_currency BEFORE INSERT OR UPDATE OF base_currency ON portfolio
FOR EACH ROW EXECUTE FUNCTION assign_base_currency_id();
ALTER TABLE ledger_entry ADD COLUMN currency_id bigint;
UPDATE ledger_entry f SET currency_id=c.id FROM currency c WHERE f.currency=c.code;
ALTER TABLE ledger_entry ALTER COLUMN currency_id SET NOT NULL,
    ADD FOREIGN KEY (currency_id,currency) REFERENCES currency(id,code);
CREATE TRIGGER assign_currency BEFORE INSERT OR UPDATE OF currency ON ledger_entry
FOR EACH ROW EXECUTE FUNCTION assign_currency_id();
ALTER TABLE market_listing ADD COLUMN currency_id bigint;
UPDATE market_listing f SET currency_id=c.id FROM currency c WHERE f.currency=c.code;
ALTER TABLE market_listing ALTER COLUMN currency_id SET NOT NULL,
    ADD FOREIGN KEY (currency_id,currency) REFERENCES currency(id,code);
CREATE TRIGGER assign_currency BEFORE INSERT OR UPDATE OF currency ON market_listing
FOR EACH ROW EXECUTE FUNCTION assign_currency_id();
ALTER TABLE financial_report ADD COLUMN currency_id bigint;
UPDATE financial_report f SET currency_id=c.id FROM currency c WHERE f.currency=c.code;
ALTER TABLE financial_report ALTER COLUMN currency_id SET NOT NULL,
    ADD FOREIGN KEY (currency_id,currency) REFERENCES currency(id,code);
CREATE TRIGGER assign_currency BEFORE INSERT OR UPDATE OF currency ON financial_report
FOR EACH ROW EXECUTE FUNCTION assign_currency_id();
ALTER TABLE country RENAME TO old_country;
ALTER TABLE sector RENAME TO old_sector;
ALTER TABLE industry RENAME TO old_industry;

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
-- Preserve broad categories previously offered in the industry dropdown.
INSERT INTO industry(code,name,sector_id) SELECT code,name,id FROM sector;
INSERT INTO industry(code,name,sector_id)
SELECT 'SEMICONDUCTORS','Halbleiter',id FROM sector WHERE code='TECHNOLOGY';

CREATE FUNCTION resolve_country(value varchar) RETURNS bigint LANGUAGE plpgsql STRICT AS $$
DECLARE result bigint;
BEGIN
    IF lower(value) IN ('united states','united states of america','vereinigte staaten','vereinigte staaten von amerika','usa') THEN value := 'US'; END IF;
    SELECT id INTO result FROM country WHERE code=upper(value);
    IF result IS NULL THEN SELECT id INTO result FROM country WHERE name=value; END IF;
    IF result IS NULL THEN
        INSERT INTO country(name) VALUES(value)
        ON CONFLICT(name) DO UPDATE SET name=excluded.name RETURNING id INTO result;
    END IF;
    RETURN result;
END $$;
SELECT resolve_country(name) FROM old_country;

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
SELECT resolve_sector(name) FROM old_sector;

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
SELECT resolve_industry(name) FROM old_industry;

ALTER TABLE instrument ADD COLUMN country_id bigint REFERENCES country(id), ADD COLUMN sector_id bigint REFERENCES sector(id);
ALTER TABLE organization ADD COLUMN country_id bigint REFERENCES country(id), ADD COLUMN industry_id bigint REFERENCES industry(id);
UPDATE instrument SET country_id=resolve_country(country), sector_id=resolve_sector(sector);
UPDATE organization SET country_id=resolve_country(country), industry_id=resolve_industry(industry_name);
CREATE OR REPLACE VIEW instrument_catalog AS
SELECT i.id,i.isin,i.symbol,i.name,i.kind,i.currency,coalesce(parent.name,explicit_sector.name) sector,
       domicile.name AS country,i.created_at,i.description,v.pe_ttm,q.close_price,q.quote_date,q.currency quote_currency
FROM instrument i LEFT JOIN organization o ON o.id=i.issuer_id
LEFT JOIN country domicile ON domicile.id=i.country_id
LEFT JOIN industry branch ON branch.id=o.industry_id
LEFT JOIN sector parent ON parent.id=branch.sector_id
LEFT JOIN sector explicit_sector ON explicit_sector.id=i.sector_id
LEFT JOIN api_eodhd_feed s ON s.instrument_id=i.id
LEFT JOIN LATERAL (
    SELECT pe_ttm FROM instrument_valuation
    WHERE instrument_id=i.id AND as_of_date<=current_date ORDER BY as_of_date DESC,source LIMIT 1
) v ON true
LEFT JOIN LATERAL (
    SELECT p.close_price,p.quote_date,p.currency FROM instrument_price p
    WHERE p.instrument_id=i.id AND p.quote_date<=current_date
    ORDER BY p.quote_date DESC,(p.source='MANUAL') DESC,(p.feed_id=s.feed_id) DESC NULLS LAST,p.feed_id LIMIT 1
) q ON true;

ALTER TABLE instrument DROP COLUMN country, DROP COLUMN sector;
ALTER TABLE organization DROP COLUMN country, DROP COLUMN industry_name;
DROP TABLE old_country, old_sector, old_industry;
