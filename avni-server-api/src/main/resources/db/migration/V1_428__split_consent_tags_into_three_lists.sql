-- avni-server#1140. One list of consent "tags" did three jobs, told apart by each tag's hidden group and disclosure
-- flags. It becomes three lists, and the list a code is in says what it does:
--   conditions         was group DOMAIN: fills {{conditions}} in a category's sentence
--   collectionMethods  was disclosure true: adds its own sentence to the notice
--   internalTags       everything else: never printed
-- A tag that had both flags did both jobs, so it goes into both lists and every notice keeps its text. A code a
-- purpose uses that its wording set doesn't have goes to internalTags: it printed nothing before, and isn't lost.
--
-- Some blanks in Avni's sentences get clearer names: items, names, purposes, count and days become dataItems,
-- recipientNames, recipientPurposes, retentionPeriod and replyDays.
--
-- Wording sets (released ones too), their languages, and every version's purposes (published ones too) are converted
-- in place. Published notices' documents are not touched: they already hold their final text.
--
-- Flyway runs this file in one transaction. The locks turned off below come back on at the end, and a failure
-- anywhere rolls the whole file back, locks included. No grants: a new column is covered by its table's.

-- consent_notice_purpose has row level security. The tables' owner isn't subject to it; for any other login this
-- makes the update below fail, instead of converting only the rows that login can see.
set local row_security = off;

alter table consent_notice_purpose
    add column condition_codes         jsonb not null default '[]'::jsonb,
    add column collection_method_codes jsonb not null default '[]'::jsonb,
    add column internal_tag_codes      jsonb not null default '[]'::jsonb;

-- The lists a tag belongs to, from its attributes; an unknown tag (null) is an internal tag.
create function consent_tag_split_lists(tag jsonb) returns text[] as
$$
select case
           when tag ->> 'group' = 'DOMAIN' and tag -> 'disclosure' = 'true'::jsonb then array ['conditions', 'collectionMethods']
           when tag ->> 'group' = 'DOMAIN' then array ['conditions']
           when tag -> 'disclosure' = 'true'::jsonb then array ['collectionMethods']
           else array ['internalTags'] end
$$ language sql immutable;

-- The codes that belong to one list, in the order they were in.
create function consent_tag_split_codes(codes jsonb, tags jsonb, list text) returns jsonb as
$$
select coalesce(jsonb_agg(c.code order by c.position), '[]'::jsonb)
from jsonb_array_elements_text(codes) with ordinality c(code, position)
where list = any (consent_tag_split_lists(tags -> c.code))
$$ language sql immutable;

create function consent_tag_split_structure(structure jsonb) returns jsonb as
$$
declare
    tags   jsonb := structure -> 'tags';
    result jsonb := structure;
    list   text;
begin
    if jsonb_typeof(tags) = 'object' then
        result := result - 'tags';
        foreach list in array array ['conditions', 'collectionMethods', 'internalTags']
            loop
                result := result || jsonb_build_object(list, coalesce(
                        (select jsonb_object_agg(t.code, case
                                                             when jsonb_typeof(t.attributes) <> 'object' then t.attributes
                                                             when list = 'conditions' then t.attributes - 'disclosure' - 'group'
                                                             else t.attributes - 'disclosure' end)
                         from jsonb_each(tags) t(code, attributes)
                         where list = any (consent_tag_split_lists(t.attributes))), '{}'::jsonb));
            end loop;
    end if;

    if jsonb_typeof(result -> 'domainSamples') = 'object' then
        result := jsonb_set(result, '{domainSamples}', coalesce(
                (select jsonb_object_agg(s.code, case
                                                     when jsonb_typeof(s.sample -> 'purposes') = 'array' then
                                                         jsonb_set(s.sample, '{purposes}', coalesce(
                                                                 (select jsonb_agg(case
                                                                                       when jsonb_typeof(p.purpose -> 'tags') = 'array' then
                                                                                           (p.purpose - 'tags') || jsonb_build_object(
                                                                                                   'conditions', consent_tag_split_codes(p.purpose -> 'tags', tags, 'conditions'),
                                                                                                   'collectionMethods', consent_tag_split_codes(p.purpose -> 'tags', tags, 'collectionMethods'),
                                                                                                   'internalTags', consent_tag_split_codes(p.purpose -> 'tags', tags, 'internalTags'))
                                                                                       else p.purpose end order by p.position)
                                                                  from jsonb_array_elements(s.sample -> 'purposes') with ordinality p(purpose, position)), '[]'::jsonb))
                                                     else s.sample end)
                 from jsonb_each(result -> 'domainSamples') s(code, sample)), '{}'::jsonb));
    end if;
    return result;
end
$$ language plpgsql immutable;

-- A wording key's new keys. A group's label goes with each list that still uses the group, so DOMAIN's goes away.
create function consent_tag_split_keys(key text, tags jsonb) returns text[] as
$$
select case
           when starts_with(key, 'tags.') then
               array(select list || '.' || substr(key, length('tags.') + 1)
                     from unnest(consent_tag_split_lists(tags -> substr(key, length('tags.') + 1))) list)
           when starts_with(key, 'disclosureSentence.') then
               array ['collectionMethodSentence.' || substr(key, length('disclosureSentence.') + 1)]
           when starts_with(key, 'tagGroup.') then
               array(select distinct case list when 'collectionMethods' then 'collectionMethodGroup.' else 'internalTagGroup.' end
                                         || substr(key, length('tagGroup.') + 1)
                     from jsonb_each(case when jsonb_typeof(tags) = 'object' then tags else '{}'::jsonb end) t(code, attributes),
                          unnest(consent_tag_split_lists(t.attributes)) list
                     where t.attributes ->> 'group' = substr(key, length('tagGroup.') + 1)
                       and list <> 'conditions')
           else array [key] end
$$ language sql immutable;

create function consent_tag_split_content(content jsonb, tags jsonb) returns jsonb as
$$
select coalesce(jsonb_object_agg(new_key, case
                                              when jsonb_typeof(w.text) = 'string' then to_jsonb(
                                                      replace(replace(replace(replace(replace(w.text #>> '{}',
                                                                                              '{{items}}', '{{dataItems}}'),
                                                                                      '{{names}}', '{{recipientNames}}'),
                                                                              '{{purposes}}', '{{recipientPurposes}}'),
                                                                      '{{count}}', '{{retentionPeriod}}'),
                                                              '{{days}}', '{{replyDays}}'))
                                              else w.text end), '{}'::jsonb)
from jsonb_each(content) w(key, text),
     unnest(consent_tag_split_keys(w.key, tags)) new_key
$$ language sql immutable;

alter table consent_template_set disable trigger consent_template_set_lock;
alter table consent_template_set_language disable trigger consent_template_set_language_lock;
alter table consent_notice_purpose disable trigger consent_notice_purpose_freeze;

-- Purposes and languages first: both read their set's old structure.
update consent_notice_purpose p
set condition_codes         = consent_tag_split_codes(p.tag_codes, s.structure -> 'tags', 'conditions'),
    collection_method_codes = consent_tag_split_codes(p.tag_codes, s.structure -> 'tags', 'collectionMethods'),
    internal_tag_codes      = consent_tag_split_codes(p.tag_codes, s.structure -> 'tags', 'internalTags')
from consent_notice_version v
         join consent_template_set s on s.id = v.template_set_id
where v.id = p.consent_notice_version_id;

update consent_template_set_language l
set content = consent_tag_split_content(l.content, s.structure -> 'tags')
from consent_template_set s
where s.id = l.template_set_id;

update consent_template_set
set structure = consent_tag_split_structure(structure);

-- Nothing is dropped until every code is in one of the three lists.
do
$$
    declare
        lost text;
    begin
        select string_agg(p.uuid || ': ' || c.code, ', ')
        into lost
        from consent_notice_purpose p,
             jsonb_array_elements_text(p.tag_codes) c(code)
        where not (p.condition_codes || p.collection_method_codes || p.internal_tag_codes) @> to_jsonb(c.code);
        if lost is not null then
            raise exception 'Consent notice purposes would lose their tags: %', lost;
        end if;
    end
$$;

alter table consent_template_set enable trigger consent_template_set_lock;
alter table consent_template_set_language enable trigger consent_template_set_language_lock;
alter table consent_notice_purpose enable trigger consent_notice_purpose_freeze;

alter table consent_notice_purpose drop column tag_codes;

drop function consent_tag_split_content(jsonb, jsonb);
drop function consent_tag_split_keys(text, jsonb);
drop function consent_tag_split_structure(jsonb);
drop function consent_tag_split_codes(jsonb, jsonb, text);
drop function consent_tag_split_lists(jsonb);
