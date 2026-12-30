with source as (
    select * from {{ source('raw', 'orders') }}
)
select
    order_id,
    customer_id,
    gross_amount_eur,
    coalesce(discount_eur, 0) as discount_eur,
    gross_amount_eur - coalesce(discount_eur, 0) as net_amount_eur,
    ordered_at
from source
where status != 'void'
