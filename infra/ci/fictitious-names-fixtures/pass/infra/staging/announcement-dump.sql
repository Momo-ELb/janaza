--
-- PostgreSQL database dump: fixture of infra/ci/check-fictitious-names.sh --self-test. Every deceased name below is
-- acceptable.
--

COPY public.announcement (id, commune, deceased_display, deceased_gender) FROM stdin;
0192f1a0-0000-7000-8000-000000000001	Evere	Fictif Dump	MALE
0192f1a0-0000-7000-8000-000000000002	Forest	\N	FEMALE
0192f1a0-0000-7000-8000-000000000003	Uccle	une sœur de la communauté	FEMALE
\.

COPY public.commune (id, name) FROM stdin;
21001	Anderlecht
\.

COPY public.announcement (id, deceased_display) FROM stdin WITH (FORMAT csv, HEADER true);
id,deceased_display
0192f1a0-0000-7000-8000-000000000005,"Fictif Csv, Guillemets"
0192f1a0-0000-7000-8000-000000000006,
\.
