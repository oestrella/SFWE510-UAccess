-- Use the course list supplied for this class project
-- These records load only when development demo data is enabled
INSERT INTO courses (id, course_code, title, description, credits, active) VALUES
 ('10000000-0000-0000-0000-000000000101', 'SFWE502', 'Software DevSecOps', 'Class project sample from the supplied course list', 3, true),
 ('10000000-0000-0000-0000-000000000102', 'SFWE503', 'Software Project Management', 'Class project sample from the supplied course list', 3, true),
 ('10000000-0000-0000-0000-000000000103', 'SFWE504', 'Software Requirements Analysis and Test', 'Class project sample from the supplied course list', 3, true),
 ('10000000-0000-0000-0000-000000000104', 'SFWE505', 'Software Architecture and Design', 'Class project sample from the supplied course list', 3, true),
 ('10000000-0000-0000-0000-000000000105', 'SFWE506', 'Distributed Computer', 'Class project sample from the supplied course list', 3, true),
 ('10000000-0000-0000-0000-000000000106', 'SFWE501', 'SW Assurance', 'Class project sample from the supplied course list', 3, true),
 ('10000000-0000-0000-0000-000000000107', 'SFWE508', 'Data Mining', 'Class project sample from the supplied course list', 3, true),
 ('10000000-0000-0000-0000-000000000108', 'SFWE509', 'Cloud Computing Principles and Practices', 'Class project sample from the supplied course list', 3, true),
 ('10000000-0000-0000-0000-000000000109', 'SFWE510', 'Cloud Native Software Engineering', 'Class project sample from the supplied course list', 3, true),
 ('10000000-0000-0000-0000-000000000110', 'SFWE511', 'Software for Industrial Control Systems', 'Class project sample from the supplied course list', 3, true),
 ('10000000-0000-0000-0000-000000000111', 'SFWE512', 'Robotics', 'Class project sample from the supplied course list', 3, true),
 ('10000000-0000-0000-0000-000000000112', 'SFWE513', 'Software Engineering Research Methods', 'Class project sample from the supplied course list', 3, true),
 ('10000000-0000-0000-0000-000000000113', 'CSE501', 'Operating System Design', 'Class project sample from the supplied course list', 3, true),
 ('10000000-0000-0000-0000-000000000114', 'ECE503', 'Probability and Random Processes for Engineering Applications', 'Class project sample from the supplied course list', 3, true),
 ('10000000-0000-0000-0000-000000000115', 'ECE509', 'Cybersecurity Concept, Theory, Practice', 'Class project sample from the supplied course list', 3, true),
 ('10000000-0000-0000-0000-000000000116', 'ECE513', 'Web Development and the IoT', 'Class project sample from the supplied course list', 3, true),
 ('10000000-0000-0000-0000-000000000117', 'ECE523', 'Engineering Applications of Machine Learning and Data Analytics', 'Class project sample from the supplied course list', 3, true),
 ('10000000-0000-0000-0000-000000000118', 'ECE562', 'Computer Architecture and Design', 'Class project sample from the supplied course list', 3, true),
 ('10000000-0000-0000-0000-000000000119', 'ECE576A', 'Engineering of Computer Based Systems', 'Class project sample from the supplied course list', 3, true),
 ('10000000-0000-0000-0000-000000000120', 'ECE576B', 'Embedded System Design and Optimization', 'Class project sample from the supplied course list', 3, true),
 ('10000000-0000-0000-0000-000000000121', 'ECE579', 'Principles of Artificial Intelligence', 'Class project sample from the supplied course list', 3, true),
 ('10000000-0000-0000-0000-000000000122', 'SIE533', 'Fundamentals of Data Science for Engineers', 'Class project sample from the supplied course list', 3, true),
 ('10000000-0000-0000-0000-000000000123', 'SIE558', 'Model Based Systems Engineering', 'Class project sample from the supplied course list', 3, true),
 ('10000000-0000-0000-0000-000000000124', 'SIE577', 'Introduction to Biomedical Informatics', 'Class project sample from the supplied course list', 3, true)
-- Repeated development startup should not duplicate or overwrite courses
ON CONFLICT DO NOTHING;
