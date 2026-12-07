alter table innlesing
    add column endringshistorikk jsonb not null default '[]'::jsonb;

alter table barnetrygdmottaker
    add column endringshistorikk jsonb not null default '[]'::jsonb;

alter table barnetrygdinformasjon
    add column endringshistorikk jsonb not null default '[]'::jsonb;

alter table barnetrygd_endring
    add column endringshistorikk jsonb not null default '[]'::jsonb;
