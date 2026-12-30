-- How the parts of the website are arranged, and smaller choices about them. Colour, letters and corners stay the company's own.
ALTER TABLE website.site ADD COLUMN design text NOT NULL DEFAULT 'CLEAN' CHECK (design IN ('CLEAN', 'FASHION', 'FOOD', 'TECH', 'HOME', 'PLAY')),
    ADD COLUMN looks jsonb NOT NULL DEFAULT '{}';
ALTER TABLE website.other_site ADD COLUMN design text NOT NULL DEFAULT 'CLEAN' CHECK (design IN ('CLEAN', 'FASHION', 'FOOD', 'TECH', 'HOME', 'PLAY')),
    ADD COLUMN looks jsonb NOT NULL DEFAULT '{}';
ALTER TABLE website.site DROP CONSTRAINT site_font_check, ADD CONSTRAINT site_font_check CHECK (font IN ('MODERN', 'CLASSIC', 'FRIENDLY', 'ELEGANT', 'WARM', 'ROUND', 'SHARP'));
ALTER TABLE website.other_site DROP CONSTRAINT other_site_font_check, ADD CONSTRAINT other_site_font_check CHECK (font IN ('MODERN', 'CLASSIC', 'FRIENDLY', 'ELEGANT', 'WARM', 'ROUND', 'SHARP'));
-- Whether Google, Facebook and others may read all products as one list.
ALTER TABLE website.site ADD COLUMN feed boolean NOT NULL DEFAULT false;
