-- Consulta de solo lectura para PostgreSQL (SGI Comando).
-- Los UUID provienen del listado entregado por el usuario.
-- Muestra asignaciones no eliminadas, incluidas las de planes borrador o publicados.
-- Para ver solo turnos vigentes o futuros, active el filtro indicado al final.
-- Si un UUID no coincide con ninguna asignación, aparece una fila sin datos de agente.
WITH ids(orden, id) AS (
  VALUES
    (1, 'a1b236a0-c4cb-4f7e-9ad2-bfbf33733ae5'::uuid),
    (2, '018a6769-ca8f-4f2d-b724-973da2118a7e'::uuid),
    (3, '9aafbe52-655d-4b9e-817a-30eb7fedc7c9'::uuid),
    (4, '4098259c-c950-44de-8828-f0bc4eca2d16'::uuid),
    (5, '663beaa0-11db-4bb7-beb7-d2d26df48a54'::uuid),
    (6, '18842399-2c3f-4625-9ca6-e255cba08bb8'::uuid),
    (7, '802d6c0e-95d3-491e-96b1-8d30fffcb930'::uuid),
    (8, 'c501bcee-2eee-45dc-983a-f56c3db058b6'::uuid),
    (9, '7e2d842f-c83c-493e-9555-f549237b019b'::uuid),
    (10, 'cf853656-4bf3-439d-9544-dcfb9e2777e7'::uuid),
    (11, 'e327e353-d6ae-4f93-ba07-8f0dc6e98e2f'::uuid),
    (12, '1ed670ca-8a55-4d38-a1ee-341fd17c4c9c'::uuid),
    (13, '60f0980f-4bc7-4838-8fd4-ce67d4e21750'::uuid),
    (14, '085e85ab-54de-4023-af24-d63f6dde553b'::uuid),
    (15, 'fcd11195-9e48-414e-8223-ded8735196fe'::uuid),
    (16, '8f454f95-3bd9-433e-a423-0a319ec14841'::uuid),
    (17, '3ddb40e2-d976-4d0c-9369-e8b3804b0d32'::uuid),
    (18, 'e1d07c94-96f9-4acd-9e44-d82172a7d1d4'::uuid),
    (19, '6689f2e1-c792-4b72-a594-dfc8b1e827fc'::uuid),
    (20, '0042af09-87b6-4230-9040-49b48a526e79'::uuid),
    (21, '245718f4-85ea-427b-adf8-bfd68567074d'::uuid),
    (22, '76e8f5ee-83f7-4a4a-a26f-0a8d75a557d2'::uuid),
    (23, '745fae43-9aae-4c8b-ab68-0258743c437a'::uuid),
    (24, '0d6bb3f7-e6f0-4a45-b78e-1bdf5a7c5d4f'::uuid),
    (25, '55ff7b31-6ec8-4ee4-8fee-c83b23e101c5'::uuid),
    (26, '1ae2287c-9116-4409-8d48-c5d21057841a'::uuid),
    (27, '3a991834-0939-4124-93fb-8f030b3ad5f6'::uuid),
    (28, '6297012d-e9f1-4713-9089-8106ebde0549'::uuid),
    (29, '3440007e-093f-44f6-8f18-ba8bafbdcf10'::uuid),
    (30, 'e4304239-d545-4f34-84c1-c14a110cf96b'::uuid),
    (31, '5413cb32-e601-456d-9fd0-3c5ce6dfe033'::uuid),
    (32, 'b8c1488e-6a3c-4ecf-88f3-680365869bbf'::uuid),
    (33, 'e761090b-478d-41d8-a43e-0816cfcd60b2'::uuid),
    (34, 'e1beec5e-f7d4-4ed1-b602-865dd5df1205'::uuid),
    (35, '67457c80-499f-4c44-95e9-aca6a5752fb5'::uuid),
    (36, '9f7de987-fb9a-4eec-b8c7-fa64bce3c8fe'::uuid),
    (37, '02ac2906-6fe3-4565-b861-e4cd923d8dc1'::uuid),
    (38, 'bf5fd284-7831-45b2-a0c5-5965626eb9c1'::uuid),
    (39, '595c1dfc-5a4d-433d-bd59-be3b1ece4e6f'::uuid),
    (40, '22227416-6bf1-4b39-8100-0f5b8efcab6d'::uuid),
    (41, 'e67019ba-a186-4a52-ba3d-298de9678d9d'::uuid),
    (42, '3c8191bb-3184-4dae-8047-074a407c6292'::uuid),
    (43, 'd757fb27-1e90-4182-9ece-7ec7b19bedc9'::uuid),
    (44, '57f8fdf5-0246-4a47-b093-5efb5069a5be'::uuid),
    (45, '31f63cf1-8a21-4e04-a635-3e6fad177177'::uuid),
    (46, 'bbcc0887-741f-4103-b298-7ba4ed053809'::uuid),
    (47, '00d793d5-aa4b-45f5-97fc-953edc80c40b'::uuid),
    (48, 'a9968daa-b79a-4759-9455-c86248619ba3'::uuid),
    (49, '267ba983-201e-498f-81bd-1370a21b2541'::uuid),
    (50, 'e9b95335-c1ba-43d5-a66f-5e213cdfbc76'::uuid),
    (51, 'f5951ffc-c460-44ea-a798-2c0e12fa7282'::uuid),
    (52, '29a8ab63-be1f-4d0e-b78b-a1bdd59870f2'::uuid),
    (53, '6647c7b1-19ac-4265-8b78-e4965419e23c'::uuid),
    (54, '2dce5bf1-540a-40ce-a308-6473dfbc3627'::uuid),
    (55, 'e5cdc644-310d-4e27-bc3c-848f66344a8d'::uuid),
    (56, 'bef8a1f8-6d3c-4b7f-beb3-ee48d2369f11'::uuid),
    (57, '474a328e-4450-4ecb-aaae-ce069b3009e7'::uuid),
    (58, '1a262fb1-c754-4cb8-ab2c-82df75e98dbb'::uuid),
    (59, 'b2503b72-115f-428f-b726-ad4885485b40'::uuid),
    (60, 'c1b1c7f5-48cf-4583-9d4a-a0f2e687e618'::uuid),
    (61, 'a4226306-0212-42cd-9fa1-2a02d2979a49'::uuid),
    (62, '176d29ff-6dcd-4f70-b6b2-0f3160d4bf52'::uuid),
    (63, '698e3b0e-64fc-41f1-8e23-d58016b38e7a'::uuid),
    (64, 'c5225cc1-1e47-43e8-ab93-74f689d671fa'::uuid),
    (65, 'b7af0308-5729-41f0-a29d-f5858dd73765'::uuid),
    (66, '6df19e62-3d48-44de-a790-d01ac8dd7d9b'::uuid),
    (67, 'c2679d18-fb08-46c5-8e03-bafa5cb9d82a'::uuid),
    (68, '0cc79bec-6433-4d9b-a849-f88eab0cf8bb'::uuid),
    (69, '05a26214-2f6b-47ac-992e-5f5b314c1f23'::uuid),
    (70, 'f900b746-452b-4004-825c-85dd456500b3'::uuid),
    (71, 'bfb055e6-fd47-4cc7-9daf-cfa389cfc5ac'::uuid),
    (72, '9d58626d-2d18-4e64-8109-8c6ee0b262d1'::uuid),
    (73, 'de7b67e2-bce4-4e2b-8671-c5ee878ae64e'::uuid),
    (74, '2f9a2101-4e5d-4d61-99db-7d03210c693f'::uuid),
    (75, '4c399df5-3822-4d92-9085-45ba4d41f288'::uuid),
    (76, '11c1b9ef-296e-4f24-b5e6-423a6399886c'::uuid),
    (77, '4824a83e-a52b-4010-a2d2-88e2462763b6'::uuid),
    (78, '19318aba-cd61-471f-a938-06ca566ffffe'::uuid),
    (79, '45221b7c-bd6d-4dea-8bb7-c37c82d09117'::uuid),
    (80, '429c07cf-efd2-464a-9613-c504e58ad5b4'::uuid),
    (81, '12585618-17be-4f00-ad46-642dc50570ac'::uuid),
    (82, '17a0bebe-47f4-4f55-9f64-ea601fd014a1'::uuid),
    (83, '0d8f9e68-9bf2-4c5b-8c93-933e8f435149'::uuid),
    (84, 'c054a025-079e-4975-b101-a22b8332cbfb'::uuid),
    (85, 'e3bae105-9313-4c04-871a-dc20977c6343'::uuid),
    (86, '3c1e0177-c052-4e5d-bbb0-280320e9e9ea'::uuid),
    (87, '68db1fc7-b247-4580-96aa-9cfc0297ff39'::uuid),
    (88, 'c3a90ba3-d7ad-4e6e-85ee-847b2daec1b7'::uuid),
    (89, 'cf827a8b-76fb-4b19-9a75-5f400ddc9675'::uuid),
    (90, '165fecd3-69df-4fc5-a102-9cfc575e1277'::uuid),
    (91, '1efbb9cc-10cf-4cbd-b574-462c19fc807b'::uuid),
    (92, '81e70961-cbd9-4aea-87e0-f47801201d08'::uuid),
    (93, 'fd92160b-f78b-45d3-a2b1-fc9254742404'::uuid),
    (94, '558499cc-a0db-4309-b926-47d4cd0d3bf2'::uuid),
    (95, 'bf707470-ed90-4b0f-bdb0-15d9172f2900'::uuid),
    (96, 'fc87387e-4e5d-487c-966c-cf102fef0d35'::uuid),
    (97, 'ebd82476-9e7b-4945-8098-66ee504407f7'::uuid),
    (98, '0ffe2585-ba48-4634-bd63-16c427703962'::uuid),
    (99, '106805e1-f086-4ab3-8fdb-966a44e02fcd'::uuid),
    (100, 'ff66ccbf-3f63-43c9-aeda-c0e920a9a2e5'::uuid),
    (101, '56eef2b3-9af9-48e4-a61e-3ddf84c5a905'::uuid),
    (102, 'd022b180-f993-4908-ac39-d65fa7913cb1'::uuid),
    (103, 'b94a7a1d-4f9c-4e7b-91a3-d9b782637924'::uuid),
    (104, '9c56e8a6-8cd8-4138-85a4-bc5fb21eeb46'::uuid),
    (105, '4a35d25f-9f44-4516-a239-3bc8dea3b4f3'::uuid),
    (106, '0acfe7b4-db67-4589-9d7d-4815deda4975'::uuid),
    (107, '33041cc8-89ec-47f8-b9ed-c410ee7ef056'::uuid),
    (108, '42ed670e-cdae-417d-8608-4a99b37311e9'::uuid),
    (109, '446b9fb0-f423-4619-a5a3-bb7a29f8735c'::uuid),
    (110, 'd2086b8c-d26a-4dc6-ba2a-ab4bdd6503ac'::uuid),
    (111, '487d8058-0265-4674-ad19-debb96fbe165'::uuid),
    (112, '0ea0ab2c-31e0-4d7b-9cdd-dcb14b3ce10f'::uuid),
    (113, '31cc64e8-69ce-43f1-bf79-fd9373877970'::uuid),
    (114, 'f2505c9c-e7ea-4237-90f8-05bc2ba1a37b'::uuid),
    (115, 'ae0608bb-5bb2-41be-9bb1-0303221e0865'::uuid),
    (116, '15be78f7-4c7f-49f2-a7bc-e7efae932e32'::uuid),
    (117, 'a52b9310-4366-457d-a6db-ffd15a78909b'::uuid),
    (118, 'bcc46686-a590-411e-8bb3-18d07bc2836c'::uuid),
    (119, 'cf8403be-83e2-4978-b230-e5f839c9949f'::uuid),
    (120, 'efcbf41e-ff01-499d-8ef4-6160d5f1d47a'::uuid),
    (121, '058386f2-c204-4c58-8566-3f7d9b900d61'::uuid),
    (122, '2f84ac6d-fffc-4257-a226-5a4d9b578ab2'::uuid),
    (123, '10f99f58-ec9d-4444-a668-65d003c1b0f7'::uuid),
    (124, 'cc653a88-d5d4-4698-9d4f-98e19197d1d7'::uuid),
    (125, '9f7eefad-d3c3-4653-9661-7780baa29fb5'::uuid),
    (126, '943ee44c-e958-4092-93eb-8dd5e8f9e30e'::uuid),
    (127, '28bd1d2f-bc78-4923-88c2-cb517ab93f2e'::uuid),
    (128, 'fde09d42-d03d-4620-aa2d-b107afa050b4'::uuid),
    (129, '5f2087b5-784e-4f8d-a523-00723c4c2ae1'::uuid),
    (130, 'fb0aba65-2da7-4c22-b399-5c0a2a385adc'::uuid),
    (131, 'f7506924-c295-4f78-a7f3-d429e715333f'::uuid),
    (132, '58c5f431-a9e6-4132-aede-33ea8f3618b5'::uuid),
    (133, 'cbfa3307-5b40-4a47-abef-d4d016ead1b1'::uuid),
    (134, '481ac17d-d859-4cf0-b2aa-a02420f63af7'::uuid),
    (135, 'faa98f3a-2b0a-4487-91b6-eb03aa208fe7'::uuid),
    (136, 'c216132d-5de9-4c04-bca8-357eebf631b7'::uuid),
    (137, '2924d89f-0a9e-40cc-9fbf-83c6b77fa919'::uuid),
    (138, '2a7365a2-0508-4a61-85f0-057b367a3e65'::uuid),
    (139, 'c10680a8-8763-40c4-a147-a0a1e8fb5693'::uuid),
    (140, '1684f36c-54f3-4764-a50a-afe4d4346bc6'::uuid),
    (141, '3b0bb186-05e7-4463-8acd-a0ca0b29bcbd'::uuid),
    (142, '8b1840ef-4d58-4982-a7c6-a6b56d3aa1e9'::uuid),
    (143, 'a5729aca-931d-45ef-b2f9-9ae11ae2be63'::uuid),
    (144, '232310d8-2409-4065-ab77-f0535b58340b'::uuid),
    (145, 'a4890144-b5fd-42fa-8279-2793a334b95b'::uuid),
    (146, 'bb57d11e-3822-466f-a911-a2516f89a547'::uuid),
    (147, 'f1ac62fe-d9f2-4302-ad00-d642f7a1a82a'::uuid),
    (148, '9de87a5a-8250-432b-8762-3552feb79f58'::uuid),
    (149, '549bc119-a733-4129-ac20-e79d7c827a9d'::uuid),
    (150, 'edbb195a-11cb-4cae-905b-3ac7a0bd6e39'::uuid),
    (151, '8a6fefbc-4340-4dc6-8dd1-08723e9dd02e'::uuid),
    (152, 'a68a615c-898c-4c75-9805-895e8bdf7f5c'::uuid),
    (153, '008ddc29-81b0-4499-934d-57612dda26e5'::uuid),
    (154, '4e35e02e-baf9-434a-a307-c5f82c287d6d'::uuid),
    (155, '41c615c4-a231-41c7-bac6-87ae7fd7fc3a'::uuid),
    (156, 'e6497c05-9dd4-480f-a2c6-f3f19ffadfbd'::uuid),
    (157, '5cbe00b9-7e35-47da-80b3-d07806cd5056'::uuid),
    (158, '4fb9e97d-4146-4e08-b97b-7ff82e99b51e'::uuid),
    (159, '71906acf-aaf1-4937-ba8e-4def053387a0'::uuid),
    (160, 'b2887f70-beaa-41da-8515-50ab20c54079'::uuid),
    (161, '77a5d745-8d8c-4053-8d28-f61b0a4f793a'::uuid),
    (162, '1eb6dc7e-61f1-442b-9ceb-f805e72ce24f'::uuid),
    (163, '60fdfaf9-5ed3-44f6-a024-c3e55fca93c4'::uuid),
    (164, 'beb373a2-ec97-4ef3-ba31-8737714cec9a'::uuid),
    (165, '643c698e-1bc2-4fb1-b94c-e747354d5869'::uuid),
    (166, '21973a79-1d27-4f01-b5ab-27168ba656db'::uuid),
    (167, 'a9233a91-7493-4419-b1e7-92bab64b19e2'::uuid),
    (168, '0bf51843-1d2f-4d55-a938-96c0b8e1a852'::uuid),
    (169, '29f832b5-2441-4213-8d8f-828e5e8b6644'::uuid),
    (170, 'dc68ee63-05e6-4d96-aeb8-8966021fad55'::uuid),
    (171, 'ec411949-a01f-4b4c-a90b-efbd1905980e'::uuid),
    (172, '57560ede-4fa1-4cdb-a642-c4bf08df49f8'::uuid),
    (173, '64559b3e-f31b-4010-a9de-fdb2820e928e'::uuid),
    (174, 'a4fb3ef8-59c9-425a-bf2b-6ea9c2957cfd'::uuid),
    (175, '1eed25af-0711-4387-8807-c980ea54aa21'::uuid),
    (176, 'bb07bee7-6dcf-40b0-b9bf-ddb69c41ed5f'::uuid)
),
coincidencias AS (
  SELECT
    i.orden,
    i.id AS id_buscado,
    CASE
      WHEN i.id = a.id THEN 'ASIGNACION'
      WHEN i.id = COALESCE(a.actual_employee_id, a.employee_id) THEN 'AGENTE_EFECTIVO'
      WHEN i.id = a.employee_id THEN 'AGENTE_ORIGINAL'
      WHEN i.id = sh.id THEN 'TURNO'
      WHEN i.id = po.id THEN 'PUESTO'
      WHEN i.id = pt.id THEN 'PUNTO'
    END AS coincide_con,
    a.id AS asignacion_id,
    a.status AS estado_asignacion,
    ap.status AS estado_plan,
    ap.week_start AS semana_plan,
    COALESCE(a.actual_employee_id, a.employee_id) AS agente_id,
    e.full_name AS agente,
    e.identification_number AS identificacion,
    c.name AS compania,
    pt.client_name AS cliente,
    pt.code AS punto_codigo,
    pt.name AS punto,
    po.code AS puesto_codigo,
    po.name AS puesto,
    sh.starts_at AS inicio_turno,
    sh.ends_at AS fin_turno
  FROM ids i
  LEFT JOIN operational_assignment a
    ON a.status <> 'REMOVED'
   AND (
      i.id = a.id
      OR i.id = a.employee_id
      OR i.id = a.actual_employee_id
      OR i.id = a.shift_occurrence_id
      OR EXISTS (
        SELECT 1
        FROM shift_occurrence sx
        JOIN post px ON px.id = sx.post_id
        WHERE sx.id = a.shift_occurrence_id
          AND (i.id = px.id OR i.id = px.point_id)
      )
   )
  LEFT JOIN assignment_plan ap
    ON ap.id = a.assignment_plan_id
   AND ap.instance_country_id = a.instance_country_id
  LEFT JOIN shift_occurrence sh
    ON sh.id = a.shift_occurrence_id
   AND sh.instance_country_id = a.instance_country_id
  LEFT JOIN post po
    ON po.id = sh.post_id
   AND po.instance_country_id = a.instance_country_id
  LEFT JOIN point pt
    ON pt.id = po.point_id
   AND pt.instance_country_id = a.instance_country_id
  LEFT JOIN company c
    ON c.id = pt.company_id
   AND c.instance_country_id = a.instance_country_id
  LEFT JOIN employee_operational_snapshot e
    ON e.employee_id = COALESCE(a.actual_employee_id, a.employee_id)
   AND e.instance_country_id = a.instance_country_id
  -- Para mostrar solo turnos vigentes o futuros, descomente la línea siguiente:
  -- WHERE sh.ends_at >= now()
)
SELECT
  id_buscado,
  COALESCE(coincide_con, 'SIN_ASIGNACION') AS coincide_con,
  agente,
  identificacion,
  agente_id,
  compania,
  cliente,
  punto_codigo,
  punto,
  puesto_codigo,
  puesto,
  inicio_turno,
  fin_turno,
  estado_asignacion,
  estado_plan,
  semana_plan,
  asignacion_id
FROM coincidencias
ORDER BY orden, inicio_turno DESC NULLS LAST, asignacion_id;
