--
-- PostgreSQL database dump: fixture of infra/ci/check-fictitious-names.sh --self-test. The checker must report every
-- line that holds the unmarked test name, and no other line.
--

COPY public.announcement (id, commune, deceased_display, deceased_gender) FROM stdin;
0192f1a0-0000-7000-8000-000000000001	Evere	Sans Marqueur	MALE
0192f1a0-0000-7000-8000-000000000002	Forest	\N	FEMALE
0192f1a0-0000-7000-8000-000000000003	Uccle	Fictif Dump	MALE
0192f1a0-0000-7000-8000-000000000004	Jette	Sans Marqueur	FEMALE
\.

COPY public.announcement (id, deceased_display) FROM stdin WITH (FORMAT csv, HEADER true);
id,deceased_display
0192f1a0-0000-7000-8000-000000000005,"Sans Marqueur"
0192f1a0-0000-7000-8000-000000000006,Fictif Csv
\.
