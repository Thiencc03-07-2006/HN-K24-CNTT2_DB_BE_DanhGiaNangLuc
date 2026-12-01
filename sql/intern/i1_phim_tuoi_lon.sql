-- I1. Phim dành cho khán giả từ 16 tuổi (xem đề). Viết MỘT câu SELECT bên dưới, kết thúc bằng dấu ;
select title, age_rating, duration_min
from movies
where age_rating = 'T16'
   or age_rating = 'T18'
order by age_rating desc, title asc;