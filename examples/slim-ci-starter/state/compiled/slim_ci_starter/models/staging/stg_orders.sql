with source as (
    select * from raw_erp.orders
)
select
    order_id,
    customer_id,
    gross_amount_eur,
    ordered_at
from source
where status != 'void'
